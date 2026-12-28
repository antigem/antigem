package acp

import (
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"
)

// A child identity is scoped to this connection and the announcing root.
// The peer controls work. Only a current cancellation marker permits a
// client-initiated action. Replayed history can contribute identity only.
type Branch struct {
	ID          string   `json:"id"`
	Parent      string   `json:"parent"`
	Title       string   `json:"title,omitempty"`
	Description string   `json:"description,omitempty"`
	State       string   `json:"state"`
	Reason      string   `json:"reason,omitempty"`
	Review      string   `json:"review,omitempty"`
	Epoch       uint64   `json:"epoch"`
	Pending     bool     `json:"pending"`
	Stale       bool     `json:"stale"`
	Background  int      `json:"background"`
	Cwd         string   `json:"cwd,omitempty"`
	Directories []string `json:"directories,emitnull"`
	cancel      bool
}
type BranchList struct {
	Root     string   `json:"root"`
	Children []Branch `json:"children"`
	Followup string   `json:"followup,omitempty"`
	Missing  bool     `json:"missing"`
}

func (c *Conn) inBranch(id, ancestor string) bool {
	for i := 0; i < 128 && id != ""; i++ {
		if id == ancestor {
			return true
		}
		id = c.children[id]
	}
	return false
}

func (c *Conn) patchBranch(session string, u jsontext.Value, historical bool) error {
	var patch struct {
		Tag         string         `json:"sessionUpdate"`
		ID          string         `json:"sessionId"`
		Title       jsontext.Value `json:"title"`
		Description jsontext.Value `json:"description"`
		Caps        jsontext.Value `json:"capabilities"`
		State       jsontext.Value `json:"state"`
	}
	if json.Unmarshal(u, &patch) != nil {
		return ErrProtocol
	}
	if patch.Tag == "state_update" {
		if b := c.branches[session]; b != nil && !historical {
			return c.branchState(b, u)
		}
		return nil
	}
	if patch.Tag != "subagent_update" {
		return nil
	}
	if c.peer.Version == 1 && !c.features.Children {
		return ErrProtocol
	}
	if !c.knownSession(session) || !validID(patch.ID) || patch.ID == c.controls.session || c.inBranch(session, patch.ID) {
		return ErrProtocol
	}
	if c.children == nil {
		c.children = map[string]string{}
	}
	if c.branches == nil {
		c.branches = map[string]*Branch{}
	}
	b := c.branches[patch.ID]
	if b == nil {
		if len(c.children) >= 127 {
			return ErrCapacity
		}
		depth := 1
		for p := session; p != c.controls.session; p = c.children[p] {
			depth++
			if p == "" || depth > 32 {
				return ErrProtocol
			}
		}
		if old := c.children[patch.ID]; old != "" && old != session {
			return ErrProtocol
		}
		b = &Branch{ID: patch.ID, Parent: session, State: "unknown", Stale: historical, Background: -1}
		c.children[patch.ID] = session
		c.branches[patch.ID] = b
	} else if b.Parent != session {
		return ErrProtocol
	}
	if patch.Title != nil {
		if json.Unmarshal(patch.Title, &b.Title) != nil || !authText(b.Title, 1024) {
			return ErrProtocol
		}
	}
	if patch.Description != nil {
		if json.Unmarshal(patch.Description, &b.Description) != nil || !authText(b.Description, 4096) {
			return ErrProtocol
		}
	}
	if historical {
		return nil
	}
	b.Stale = false
	if patch.Caps != nil {
		var caps struct {
			Cancel jsontext.Value `json:"cancel"`
		}
		b.cancel = json.Unmarshal(patch.Caps, &caps) == nil && caps.Cancel.Kind() == '{'
		b.Review = ""
	}
	if err := c.trackChild(encode(map[string]any{"update": u})); err != nil {
		return err
	}
	roots := c.childPaths[b.ID]
	if len(roots.cwd) > 4096 {
		return ErrCapacity
	}
	total := 0
	for _, p := range roots.directories {
		total += len(p)
	}
	if total > 16384 {
		return ErrCapacity
	}
	b.Cwd = roots.cwd
	b.Directories = slices.Clone(roots.directories)
	if patch.State != nil {
		if err := c.branchState(b, patch.State); err != nil {
			return err
		}
	}
	b.offerStop()
	return nil
}

func (b *Branch) offerStop() {
	if b.cancel && !b.Pending && !b.Stale && b.State != "idle" {
		if b.Review == "" {
			b.Review = rand.Text()
		}
	} else {
		b.Review = ""
	}
}

func (c *Conn) branchState(b *Branch, raw jsontext.Value) error {
	var state struct {
		Phase      string           `json:"state"`
		Reason     string           `json:"stopReason"`
		Background []jsontext.Value `json:"background"`
	}
	if json.Unmarshal(raw, &state) != nil || len(state.Background) > 128 || !authText(state.Reason, 256) {
		return ErrProtocol
	}
	switch state.Phase {
	case "running", "requires_action":
		if b.State != "running" && b.State != "requires_action" {
			b.Epoch++
			b.Review = ""
			b.Pending = false
		}
		b.Reason = ""
	case "idle":
		b.Pending = false
		b.Reason = state.Reason
		if b.Reason == "cancelled" && c.peer.Version == 1 {
			if e := c.dismissBranch(b.ID); e != nil {
				return e
			}
		}
	default:
		state.Phase = "unknown"
		b.Reason = ""
	}
	b.State = state.Phase
	b.Stale = false
	b.Background = -1
	if state.Background != nil {
		b.Background = len(state.Background)
	}
	b.offerStop()
	return nil
}
func (c *Conn) dismissBranch(session string) error {
	for k, cb := range c.incoming {
		if cb.decision != nil && cb.decision.Session == session {
			if e := c.cancelCallback(k); e != nil {
				return e
			}
		}
	}
	return nil
}
func (c *Conn) childInbox() BranchList {
	out := BranchList{Root: c.controls.session, Followup: c.parentFollowup, Missing: c.unannounced}
	for _, id := range sortedMap(c.branches) {
		item := *c.branches[id]
		item.Directories = slices.Clone(item.Directories)
		out.Children = append(out.Children, item)
	}
	return out
}
func (c *Conn) rootRequest(cb *callback) bool {
	return cb.decision == nil || cb.decision.Session == "" || cb.decision.Session == c.controls.session
}
func (c *Conn) afterCancel(method string, params jsontext.Value) bool {
	if !c.stoppingTurn && len(c.branches) == 0 {
		return false
	}
	var request struct {
		Session string `json:"sessionId"`
	}
	if json.Unmarshal(params, &request) != nil {
		return true
	}
	if request.Session == "" || request.Session == c.controls.session {
		return c.stoppingTurn
	}
	item := c.branches[request.Session]
	return c.peer.Version == 1 && item != nil && item.Pending
}
func (m *Manager) branchOperation(q localRequest, actor string, cancel bool) (BranchList, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(q.Viewer, actor)
	if e != nil {
		return BranchList{}, e
	}
	if !r.workspaceCurrent() || r.session == "" || r.closedSession {
		return BranchList{}, ErrStale
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return BranchList{}, ErrAccount
	}
	if !cancel {
		return c.childInbox(), nil
	}
	if !q.Trust || r.writer != q.Viewer.Lease || !r.grant.Write || r.blocked || q.Review == "" {
		return BranchList{}, ErrDenied
	}
	id := q.Session.ID
	child := c.branches[id]
	if id == r.session {
		if c.peer.Version != 1 || r.turn != "" || c.parentFollowup != q.Review {
			return BranchList{}, ErrStale
		}
	} else if child == nil || child.Review != q.Review || !child.cancel || child.Stale || child.Pending {
		return BranchList{}, ErrStale
	}
	if err := c.enqueue(frame{Method: "session/cancel", Params: encode(map[string]string{"sessionId": id})}, ""); err != nil {
		return BranchList{}, err
	}
	if child != nil {
		child.Pending = true
		child.Review = ""
	} else {
		c.parentFollowup = ""
	}
	if r.dialect == 1 {
		if e := c.dismissBranch(id); e != nil {
			return BranchList{}, e
		}
	}
	c.emit(Event{Kind: "branch_changed", Params: encode(map[string]string{"sessionId": id})})
	return c.childInbox(), nil
}

func (c *Conn) branchWork() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, b := range c.branches {
		if b.State == "running" || b.State == "requires_action" || b.Background > 0 {
			return true
		}
	}
	return false
}
