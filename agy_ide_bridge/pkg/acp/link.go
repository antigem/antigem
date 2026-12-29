package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"gemini-server/pkg/devicelink"
)

type LinkAction struct {
	Portal  string `json:"portal,omitempty"`
	Bind    string `json:"bind,omitempty"`
	Profile string `json:"profile,omitempty"`
	Data    []byte `json:"data,omitempty"`
	Slot    byte   `json:"slot,omitempty"`
	Read    bool   `json:"read,omitempty"`
	Write   bool   `json:"write,omitempty"`
	Stop    bool   `json:"stop,omitempty"`
	Ticket  string `json:"ticket,omitempty"`
	Handoff string `json:"handoff,omitempty"`
}
type linkControl struct {
	mu       sync.Mutex
	portal   *devicelink.Portal
	id       string
	timer    *time.Timer
	epoch    uint64
	share    *sharedConversation
	operator *devicelink.Runtime
	closed   bool
}

type sharedConversation struct {
	owner    *run
	manager  *Manager
	writer   Viewer
	actor    string
	ID       string
	slot     byte
	request  LinkAction
	turn     string
	approval *Decision
	release  func()
	active   atomic.Bool
}
type publicEntry struct {
	ID     uint64 `json:"id"`
	Role   string `json:"role"`
	Text   string `json:"text"`
	Native string `json:"-"`
}
type publicFeed struct {
	pending        map[string]string
	order          []string
	buffered       int
	rows           []publicEntry
	last, revision uint64
	trimmed        bool
	mask           *workCapture
}
type linkedUpdate struct {
	Cursor       uint64 `json:"cursor,omitempty"`
	Revision     uint64 `json:"revision,omitempty"`
	Conversation string `json:"conversation"`
	Text         string `json:"text,omitempty"`
	Choice       string `json:"choice,omitempty"`
}
type linkedPage struct {
	Conversation string        `json:"conversation"`
	Revision     uint64        `json:"revision"`
	Cursor       uint64        `json:"cursor"`
	More         bool          `json:"more"`
	Gap          bool          `json:"gap"`
	Trimmed      bool          `json:"trimmed"`
	Running      bool          `json:"running"`
	Rows         []publicEntry `json:"rows"`
}

func (b *publicFeed) add(role, id, text string, replace bool) {
	// Only explicit public text emitted since sharing started is mirrored.
	// Never forward raw update envelopes or retrieve missing history.
	if replace && id != "" {
		retained := b.rows[:0]
		for _, item := range b.rows {
			if item.Native != id || item.Role != role {
				retained = append(retained, item)
			}
		}
		if len(b.rows) != len(retained) {
			b.revision++
		}
		b.rows = retained
	}
	for text != "" {
		chunk := capText(text, 1500)
		text = text[len(chunk):]
		b.last++
		b.rows = append(b.rows, publicEntry{b.last, role, chunk, id})
		if len(b.rows) > 256 {
			b.rows[0] = publicEntry{}
			b.rows = b.rows[1:]
			b.trimmed = true
		}
	}
}
func (b *publicFeed) prompt(params jsontext.Value) {
	var q struct {
		Blocks []jsontext.Value `json:"prompt"`
	}
	if json.Unmarshal(params, &q) == nil && len(q.Blocks) > 0 {
		b.add("user", "", b.mask.public(reportText(q.Blocks[0]), 8192), false)
	}
}

// Filter complete public answers before publishing. Both credentials
// and control sequences can span arbitrary stream packets.
func (b *publicFeed) flush() {
	for _, id := range b.order {
		b.add("agent", id, b.mask.public(b.pending[id], 32768), id != "")
	}
	b.pending = nil
	b.order = nil
	b.buffered = 0
}
func (b *publicFeed) observe(event Event) {
	if event.Kind == "turn_end" {
		b.flush()
		return
	}
	if event.Kind != "notification" || event.Method != "session/update" {
		return
	}
	var q struct {
		Session string `json:"sessionId"`
		Update  struct {
			Kind    string         `json:"sessionUpdate"`
			State   jsontext.Value `json:"state"`
			Content jsontext.Value `json:"content"`
			ID      string         `json:"messageId"`
		} `json:"update"`
	}
	if json.Unmarshal(event.Params, &q) != nil || q.Session != b.mask.root || len(q.Update.ID) > 1024 {
		return
	}
	u := q.Update
	switch u.Kind {
	case "agent_message", "agent_message_chunk":
		if u.Content != nil {
			if b.pending == nil {
				b.pending = map[string]string{}
			}
			old, seen := b.pending[u.ID]
			if !seen {
				if len(b.order) >= 64 {
					b.trimmed = true
					return
				}
				b.order = append(b.order, u.ID)
			}
			text := reportText(u.Content)
			if u.Kind == "agent_message_chunk" {
				text = old + text
			}
			b.buffered -= len(old)
			if len(text) > 32768 || b.buffered+len(text) > 131072 {
				b.trimmed = true
				text = "[omitted]"
			}
			b.pending[u.ID] = text
			b.buffered += len(text)
		}
	case "state_update":
		if string(u.State) == `"idle"` {
			b.flush()
		}
	}
}
func (b *publicFeed) page(id string, q linkedUpdate, running bool) linkedPage {
	out := linkedPage{Conversation: id, Revision: b.revision, Running: running, Trimmed: b.trimmed, Cursor: q.Cursor}
	if q.Cursor > b.last || q.Revision != 0 && q.Revision != b.revision || q.Cursor != 0 && len(b.rows) > 0 && q.Cursor+1 < b.rows[0].ID {
		out.Gap = true
		out.Cursor = 0
	}
	size := 0
	for _, row := range b.rows {
		if row.ID <= out.Cursor {
			continue
		}
		if size+len(encode(row))+1 > 12<<10 || len(out.Rows) >= 48 {
			out.More = true
			break
		}
		out.Rows = append(out.Rows, row)
		out.Cursor = row.ID
		size += len(encode(row)) + 1
	}
	return out
}

func (s *sharedConversation) current() bool { return s.active.Load() && s.owner.ctx.Err() == nil }
func (s *sharedConversation) holdWriter(grant bool) bool {
	m, r := s.manager, s.owner
	m.mu.Lock()
	defer m.mu.Unlock()
	if grant {
		if !s.validLocked() || r.turn != "" || r.management || !r.remoteWriter.CompareAndSwap(false, true) {
			return false
		}
	} else if r.shared != s || !r.remoteWriter.Swap(false) {
		return true
	}
	c := r.process.conn
	c.mu.Lock()
	if c.err == nil {
		c.emit(Event{Kind: "link_writer", Params: encode(map[string]bool{"held": grant})})
	}
	c.mu.Unlock()
	return true
}
func (s *sharedConversation) withdraw() {
	if !s.active.Swap(false) {
		return
	}
	if s.release != nil {
		s.release()
	}
	m, r := s.manager, s.owner
	m.mu.Lock()
	if r.shared == s {
		r.shared = nil
		r.remoteWriter.Store(false)
		c := r.process.conn
		c.mu.Lock()
		c.public = nil
		c.mu.Unlock()
	}
	m.mu.Unlock()
}

// Internal only. A link peer never obtains or chooses an ACP viewer, account,
// path, generation, profile, option proof, URL, environment or launch vector.
func (s *sharedConversation) validLocked() bool {
	r := s.owner
	if !s.current() || r.shared != s || r.blocked || r.closedSession || r.assignment != nil || !r.workspaceCurrent() || r.writer != s.writer.Lease {
		return false
	}
	live, e := s.manager.viewer(s.writer, s.actor)
	return e == nil && live == r && !r.process.conn.accountView().Blocked
}
func (s *sharedConversation) describe(op devicelink.ConversationOp) ([]byte, error) {
	m := s.manager
	m.mu.Lock()
	defer m.mu.Unlock()
	if !s.validLocked() {
		return nil, ErrStale
	}
	r := s.owner
	info := map[string]any{"conversation": s.ID, "dialect": r.dialect, "role": op}
	if op == devicelink.DecideConversation {
		if s.approval == nil || s.approval.Expires <= time.Now().UnixMilli() {
			return nil, ErrStale
		}
		d := s.approval
		c := r.process.conn
		c.mu.Lock()
		found := false
		for _, pending := range c.incoming {
			if active := pending.decision; active != nil && active.Ticket == d.Ticket && active.Proof == d.Proof && active.claim == "" {
				found = true
				break
			}
		}
		c.mu.Unlock()
		if !found {
			return nil, ErrStale
		}
		info["request"] = map[string]any{"title": d.Title, "subject": d.Subject, "options": d.Options, "expires": d.Expires, "session": d.Session}
	}
	if op == devicelink.StopConversation && (r.turn == "" || s.turn != r.turn) {
		return nil, ErrStale
	}
	return encode(info), nil
}

func (s *sharedConversation) apply(req devicelink.LinkRequest) ([]byte, error) {
	var q linkedUpdate
	if !validJSON(req.Payload) || json.Unmarshal(req.Payload, &q, json.RejectUnknownMembers(true)) != nil || q.Conversation != s.ID {
		return nil, ErrDenied
	}
	m, r := s.manager, s.owner
	m.mu.Lock()
	if !s.validLocked() {
		m.mu.Unlock()
		return nil, ErrStale
	}
	c := r.process.conn
	ack := func() []byte { return encode(map[string]any{"conversation": s.ID, "accepted": true}) }
	switch req.Op {
	case devicelink.ObserveConversation:
		defer m.mu.Unlock()
		c.mu.Lock()
		defer c.mu.Unlock()
		if c.public == nil || !s.request.Read {
			return nil, ErrDenied
		}
		return encode(c.public.page(s.ID, q, r.turn != "")), nil
	case devicelink.PromptConversation:
		defer m.mu.Unlock()
		if !s.request.Write || !r.remoteWriter.Load() || !authText(q.Text, 8192) || strings.TrimSpace(q.Text) == "" || secretPattern.MatchString(q.Text) {
			return nil, ErrDenied
		}
		nonce := "acp-link/" + hashKey("linked", s.ID, req.Peer, req.Revision, req.Nonce)
		e := m.submitLocked(s.writer, s.actor, nonce, q.Text, nil, nil, s)
		return ack(), e
	case devicelink.StopConversation:
		m.mu.Unlock()
		if !s.request.Stop || s.turn == "" {
			return nil, ErrDenied
		}
		return ack(), m.cancelTurn(s.writer, s.actor, s.turn)
	case devicelink.DecideConversation:
		m.mu.Unlock()
		d := s.approval
		if d == nil {
			return nil, ErrDenied
		}
		for _, option := range d.Options {
			if q.Choice == option.ID && (option.Kind == "allow_once" || option.Kind == "reject_once") {
				_, e := m.resolveDecision(s.writer, s.actor, d.Ticket, DecisionReply{Proof: d.Proof, Action: "select", Option: option.ID})
				return ack(), e
			}
		}
		return nil, ErrDenied
	case devicelink.ExportConversation:
		defer m.mu.Unlock()
		if s.request.Handoff == "" {
			return nil, ErrDenied
		}
		return encode(map[string]string{"conversation": s.ID, "excerpt": s.request.Handoff}), nil
	default:
		m.mu.Unlock()
		return nil, ErrDenied
	}
}

func (m *Manager) publishConversation(runtime *devicelink.Runtime, view Viewer, actor string, choice LinkAction) (*sharedConversation, error) {
	if runtime == nil || choice.Slot == 0 || choice.Slot > 6 || !authText(choice.Handoff, 2048) || secretPattern.MatchString(choice.Handoff) ||
		len(encode(choice.Handoff)) > 8192 {
		return nil, ErrDenied
	}
	m.mu.Lock()
	r, e := m.viewer(view, actor)
	if e != nil || r.writer != view.Lease || !r.grant.Write || r.session == "" || r.closedSession || r.blocked || r.assignment != nil ||
		!r.workspaceCurrent() || r.shared != nil || r.process.conn.accountView().Blocked {
		m.mu.Unlock()
		return nil, ErrDenied
	}
	choice.Data = nil
	choice.Portal = ""
	target := &sharedConversation{ID: rand.Text(), manager: m, owner: r, writer: view, actor: actor, request: choice, turn: r.turn, slot: choice.Slot}
	label := fmt.Sprintf("ACP %d · %s · %s · %s · %s", choice.Slot, r.grant.Profile, r.grant.Account, r.chat, r.grant.Workspace)
	ops := []devicelink.ConversationOp{}
	if choice.Read {
		ops = append(ops, devicelink.ObserveConversation)
	}
	if choice.Write {
		ops = append(ops, devicelink.PromptConversation)
	}
	if choice.Stop {
		if r.turn == "" {
			m.mu.Unlock()
			return nil, ErrStale
		}
		ops = append(ops, devicelink.StopConversation)
	}
	if choice.Handoff != "" {
		ops = append(ops, devicelink.ExportConversation)
	}
	c := r.process.conn
	c.mu.Lock()
	if choice.Ticket != "" {
		for _, pending := range c.incoming {
			d := pending.decision
			if d == nil || d.Kind != "permission" || d.Ticket != choice.Ticket || d.claim != "" || d.Expires <= time.Now().UnixMilli() ||
				d.Session != r.session || !r.grant.Decide || len(d.Subject) == 0 || len(encode(d)) > 9<<10 || secretPattern.Match(encode(d)) || sensitiveName.Match(d.Subject) {
				continue
			}
			selected := *d
			selected.Options = nil
			for _, option := range d.Options {
				if option.Kind == "allow_once" || option.Kind == "reject_once" {
					selected.Options = append(selected.Options, option)
				}
			}
			if len(selected.Options) > 0 {
				target.approval = &selected
				ops = append(ops, devicelink.DecideConversation)
				label += " · " + d.Title
			}
		}
		if target.approval == nil {
			c.mu.Unlock()
			m.mu.Unlock()
			return nil, ErrDenied
		}
	}
	if choice.Read {
		c.public = &publicFeed{revision: 1, mask: newWorkCapture(r)}
	}
	c.mu.Unlock()
	// Any earlier worker review was made for an unshared conversation.
	// Withdrawal must not bring that authority back.
	r.assignmentPlan = nil
	r.shared = target
	target.active.Store(true)
	m.mu.Unlock()
	remove, e := runtime.PublishConversation(choice.Slot, devicelink.Conversation{Label: label, Current: target.current,
		Writer: target.holdWriter, Describe: target.describe, Apply: target.apply}, ops...)
	if e != nil {
		target.withdraw()
		return nil, e
	}
	target.release = remove
	context.AfterFunc(r.ctx, target.withdraw)
	return target, nil
}

func (l *linkControl) expire() {
	if l.timer != nil {
		l.timer.Stop()
		l.timer = nil
	}
	l.epoch++
	if l.share != nil {
		l.share.withdraw()
		l.share = nil
	}
	if l.portal != nil {
		l.portal.Close()
		l.portal = nil
	}
	l.id = ""
}
func (l *linkControl) shutdown() {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.closed = true
	l.expire()
}
func (l *linkControl) touch() {
	if l.timer != nil {
		l.timer.Stop()
	}
	l.epoch++
	current := l.epoch
	l.timer = time.AfterFunc(60*time.Second, func() {
		l.mu.Lock()
		defer l.mu.Unlock()
		if l.epoch == current {
			l.expire()
		}
	})
}

func (s *Local) linkOperation(ctx context.Context, op string, q localRequest) (any, error) {
	l := &s.link
	l.mu.Lock()
	defer l.mu.Unlock()
	if !s.cfg.Full || l.closed || ctx.Err() != nil {
		return nil, ErrDenied
	}
	if op == "link_open" {
		if !q.Trust || l.operator != nil || l.portal != nil {
			return nil, ErrConflict
		}
		portal, e := devicelink.OpenPortal(context.Background(), filepath.Join(s.cfg.State, "device-link"), q.Link.Profile, q.Link.Bind)
		if e != nil {
			return nil, ErrDenied
		}
		l.portal = portal
		l.id = rand.Text()
		l.touch()
		return map[string]any{"portal": l.id, "version": s.cfg.Version}, nil
	}
	operator := l.operator != nil
	if !operator {
		if l.portal == nil || q.Link.Portal != l.id {
			return nil, ErrStale
		}
		l.touch()
	}
	switch op {
	case "link_close":
		if operator {
			return nil, ErrDenied
		}
		l.expire()
	case "link_status":
		resp := map[string]any{"available": operator || l.portal != nil}
		if l.share != nil && l.share.current() {
			resp["slot"] = l.share.slot
			resp["writing"] = l.share.owner.remoteWriter.Load()
		}
		return resp, nil
	case "link_share":
		if !q.Trust {
			return nil, ErrDenied
		}
		if l.share != nil {
			if l.share.current() {
				return nil, ErrConflict
			}
			l.share.withdraw()
			l.share = nil
		}
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		runtime := l.operator
		if !operator {
			runtime = l.portal.Runtime
		}
		share, e := m.publishConversation(runtime, q.Viewer, localActor, q.Link)
		if e != nil {
			return nil, e
		}
		l.share = share
		return map[string]any{"slot": share.slot, "conversation": share.ID}, nil
	case "link_withdraw":
		if !q.Trust || l.share == nil || q.Link.Slot != l.share.slot {
			return nil, ErrStale
		}
		l.share.withdraw()
		l.share = nil
	case "link_pair", "link_exchange", "link_foreground", "link_background", "link_heartbeat":
		if operator {
			return nil, ErrDenied
		}
		if op == "link_heartbeat" {
			return struct{}{}, nil
		}
		kind := strings.TrimPrefix(op, "link_")
		if kind == "exchange" {
			kind = "conversation"
		}
		if kind == "background" && l.share != nil {
			l.share.withdraw()
			l.share = nil
		}
		body, e := l.portal.Exchange(kind, q.Link.Data)
		if e != nil {
			return nil, ErrDenied
		}
		return map[string]any{"data": body}, nil
	default:
		return nil, ErrDenied
	}
	return struct{}{}, nil
}
