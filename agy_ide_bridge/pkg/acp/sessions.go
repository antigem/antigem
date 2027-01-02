package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"path/filepath"
	"slices"
	"strings"
)

// Preserve the generic conflict classification for existing callers while
// allowing the app to distinguish a reused session ID from a stale profile.
var errSessionInUse = fmt.Errorf("%w: session already active", ErrConflict)

type sessionCapabilities struct {
	List   bool `json:"list"`
	Replay bool `json:"replay"`
	Resume bool `json:"resume"`
	Rename bool `json:"rename"`
	Close  bool `json:"close"`
	Delete bool `json:"delete"`
	Roots  bool `json:"roots"`
}

func capabilityView(p Peer) sessionCapabilities {
	replay := p.Version == 1 && p.permits("session/load") || p.Version == 2 && p.permits("session/resume")
	extra := "sessionCapabilities.additionalDirectories"
	if p.Version == 2 {
		extra = "session.additionalDirectories"
	}
	return sessionCapabilities{List: p.permits("session/list"), Replay: replay, Resume: p.permits("session/resume"),
		Rename: p.permits("session/set_title"), Close: p.permits("session/close"), Delete: p.permits("session/delete"), Roots: p.Supports(extra)}
}

type SessionInfo struct {
	ID          string   `json:"sessionId"`
	Cwd         string   `json:"cwd"`
	Directories []string `json:"additionalDirectories"`
	Title       string   `json:"title,omitempty"`
	Updated     string   `json:"updatedAt,omitempty"`
}
type sessionPage struct {
	Sessions     []SessionInfo       `json:"sessions"`
	More         bool                `json:"more"`
	Loop         bool                `json:"loop"`
	Capabilities sessionCapabilities `json:"capabilities"`
}
type sessionPages struct {
	next  *string
	seen  map[string]bool
	known map[string]SessionInfo
}
type SessionRequest struct {
	ID     string `json:"id,omitempty"`
	Title  string `json:"title,omitempty"`
	Next   bool   `json:"next,omitempty"`
	Replay bool   `json:"replay,omitempty"`
	Saved  bool   `json:"saved,omitempty"`
}

func (r *run) roots() []string {
	if r.profile.spec.Settings == nil {
		return nil
	}
	return r.profile.spec.Settings.Roots
}
func validID(id string) bool {
	return id != "" && len(id) <= 1024 && authText(id, 1024) && !strings.ContainsAny(id, "\r\n")
}
func (p *sessionPages) add(raw jsontext.Value, cwd string, caps sessionCapabilities) (sessionPage, error) {
	result := sessionPage{Capabilities: caps}
	var data struct {
		Sessions jsontext.Value `json:"sessions"`
		Next     *string        `json:"nextCursor"`
	}
	if json.Unmarshal(raw, &data) != nil || data.Sessions.Kind() != '[' || json.Unmarshal(data.Sessions, &result.Sessions) != nil ||
		len(result.Sessions) > 5000 || len(p.known)+len(result.Sessions) > 50000 {
		return sessionPage{}, ErrProtocol
	}
	for _, item := range result.Sessions {
		if !validID(item.ID) || item.Cwd != cwd || !authText(item.Title, 4096) || len(item.Updated) > 128 || len(item.Directories) > 32 {
			return sessionPage{}, ErrProtocol
		}
		if !caps.Roots && len(item.Directories) > 0 {
			return sessionPage{}, ErrProtocol
		}
		for _, dir := range item.Directories {
			if !filepath.IsAbs(dir) || dir != filepath.Clean(dir) {
				return sessionPage{}, ErrProtocol
			}
		}
	}
	for _, item := range result.Sessions {
		p.known[item.ID] = item
	}
	p.next = nil
	if data.Next != nil {
		if len(*data.Next) > 8192 || len(p.seen) > 1000 {
			return sessionPage{}, ErrCursor
		}
		if p.seen[*data.Next] {
			result.Loop = true
		} else {
			p.seen[*data.Next] = true
			p.next = data.Next
			result.More = true
		}
	}
	return result, nil
}

// Admission checks happen under the manager lock. Only the writer lease can
// manage a session or dispatch work. The original authenticated reader may
// still follow the output without becoming a second queue consumer.
func (m *Manager) controllable(v Viewer, actor string) (*run, error) {
	r, e := m.viewer(v, actor)
	if e != nil {
		return nil, e
	}
	if v.Lease != r.writer || !r.grant.Write || !r.workspaceCurrent() {
		return nil, ErrDenied
	}
	if r.management || r.blocked || r.closedSession {
		return nil, ErrConflict
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.busy || c.auth.blocked || r.grant.Purpose == "history" && !c.auth.pinned {
		return nil, ErrAccount
	}
	return r, nil
}
func (m *Manager) nativeBusy(r *run, id string) bool {
	// The bundled fixture has no persistent native session across processes.
	if id == "" || r.grant.Profile == "fixture" && r.grant.Purpose == "" {
		return false
	}
	for _, other := range m.jobs {
		if other != r && other.dialect == r.dialect && other.grant.Workspace == r.grant.Workspace &&
			other.grant.Profile == r.grant.Profile && other.grant.Account == r.grant.Account &&
			(other.opening == id || other.session == id && !other.closedSession) {
			return true
		}
	}
	return false
}
func (m *Manager) openSession(ctx context.Context, v Viewer, actor, method, id string, replay bool) (sessionSetup, error) {
	fail := sessionSetup{}
	m.mu.Lock()
	r, e := m.controllable(v, actor)
	if e != nil {
		m.mu.Unlock()
		return fail, e
	}
	if r.session != "" || r.turn != "" || m.nativeBusy(r, id) {
		m.mu.Unlock()
		return fail, ErrConflict
	}
	c := r.process.conn
	c.mu.Lock()
	caps := capabilityView(c.peer)
	if !c.peer.permits(method) || len(r.roots()) > 0 && !caps.Roots || c.stage != nil {
		c.mu.Unlock()
		m.mu.Unlock()
		return fail, ErrDenied
	}
	servers, err := m.mcpDeclarations(r)
	if err != nil {
		c.mu.Unlock()
		m.mu.Unlock()
		return fail, err
	}
	stage := newStage(r.dialect, method, id, replay)
	c.stage = stage
	c.log.retain = true
	if r.dialect == 2 {
		c.activity = &activityBook{}
		if id != "" {
			_ = c.activity.register(id)
		}
	}
	c.mu.Unlock()
	r.management = true
	r.opening = id
	m.mu.Unlock()
	params := map[string]any{"cwd": r.grant.Workspace, "mcpServers": servers}
	if caps.Roots {
		params["additionalDirectories"] = r.roots()
	}
	if id != "" {
		params["sessionId"] = id
	}
	if replay && r.dialect == 2 {
		params["replayFrom"] = map[string]string{"type": "start"}
	}
	err = setupSettings(ctx, c, r.profile.spec, id, params)
	if err == nil {
		_, err = m.dispatch(ctx, v, actor, "open/"+v.Generation, method, encode(params))
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	r.management = false
	r.opening = ""
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.stage == stage {
		c.stage = nil
	}
	if err != nil || !stage.done || c.err != nil || c.auth.blocked {
		r.blocked = true
		var fault *Fault
		if errors.As(err, &fault) && fault.Code == -32002 {
			return fail, ErrSession
		}
		if errors.Is(err, ErrInstructions) || errors.Is(err, ErrControls) {
			return fail, err
		}
		if replay {
			return fail, ErrReplay
		}
		if err != nil {
			return fail, err
		}
		return fail, ErrStale
	}
	if m.nativeBusy(r, stage.root) {
		r.blocked = true
		return fail, errSessionInUse
	}
	if !r.workspaceCurrent() || r.writer != v.Lease || !r.views[v.Lease].After(m.cfg.Now()) {
		r.blocked = true
		return fail, ErrStale
	}
	for _, g := range r.mcp.grants {
		g.mu.Lock()
		g.status.Declared = true
		g.mu.Unlock()
	}
	r.session = stage.root
	r.blocked = stage.setup.Warning
	stage.setup.Capabilities = caps
	stage.setup.Prompt = promptCapabilities(c.peer)
	r.setup = stage.setup
	return r.setup, nil
}

func (m *Manager) manageSession(ctx context.Context, op string, v Viewer, actor, nonce string, q SessionRequest) (any, error) {
	m.mu.Lock()
	r, e := m.controllable(v, actor)
	if e != nil {
		m.mu.Unlock()
		return nil, e
	}
	c := r.process.conn
	caps := capabilityView(c.peer)
	if op == "session_capabilities" {
		m.mu.Unlock()
		return caps, nil
	}
	if r.turn != "" {
		m.mu.Unlock()
		return nil, ErrConflict
	}
	id := q.ID
	params := map[string]any{}
	method := ""
	if op != "session_list" {
		if !validID(id) {
			m.mu.Unlock()
			return nil, ErrDenied
		}
		known := r.session == id
		if r.pages != nil {
			if row, ok := r.pages.known[id]; ok {
				known = true
				if op == "session_restore" && len(row.Directories) > 0 && !slices.Equal(row.Directories, r.roots()) {
					m.mu.Unlock()
					return nil, ErrDenied
				}
			}
		}
		if !known && (op != "session_restore" || !q.Saved) {
			m.mu.Unlock()
			return nil, ErrDenied
		}
		if m.nativeBusy(r, id) {
			m.mu.Unlock()
			return nil, ErrConflict
		}
		params["sessionId"] = id
	}
	switch op {
	case "session_restore":
		if r.session != "" || r.grant.Purpose != "history" {
			m.mu.Unlock()
			return nil, ErrDenied
		}
		method = "session/resume"
		if q.Replay && r.dialect == 1 {
			method = "session/load"
		}
		m.mu.Unlock()
		return m.openSession(ctx, v, actor, method, id, q.Replay)
	case "session_list":
		method = "session/list"
		params["cwd"] = r.grant.Workspace
		if !q.Next {
			r.pages = &sessionPages{seen: map[string]bool{}, known: map[string]SessionInfo{}}
		} else {
			if r.pages == nil || r.pages.next == nil {
				m.mu.Unlock()
				return nil, ErrCursor
			}
			params["cursor"] = *r.pages.next
			r.pages.next = nil
		}
	case "session_rename":
		if strings.TrimSpace(q.Title) == "" || !authText(q.Title, 1024) {
			m.mu.Unlock()
			return nil, ErrDenied
		}
		method = "session/set_title"
		params["title"] = q.Title
	case "session_delete":
		if r.session == id {
			m.mu.Unlock()
			return nil, ErrConflict
		}
		method = "session/delete"
	case "session_close":
		if r.session != id {
			m.mu.Unlock()
			return nil, ErrDenied
		}
		c.mu.Lock()
		active := len(c.incoming) != 0
		if c.activity != nil {
			for _, n := range c.activity.nodes {
				if n.active || len(n.Background) != 0 {
					active = true
					break
				}
			}
		}
		c.mu.Unlock()
		if active {
			m.mu.Unlock()
			return nil, ErrConflict
		}
		method = "session/close"
	default:
		m.mu.Unlock()
		return nil, ErrDenied
	}
	if !c.peer.permits(method) {
		m.mu.Unlock()
		return nil, ErrDenied
	}
	r.management = true
	if op == "session_delete" || op == "session_rename" {
		r.opening = id
	}
	m.mu.Unlock()
	result, err := m.dispatch(ctx, v, actor, nonce, method, encode(params))
	m.mu.Lock()
	defer m.mu.Unlock()
	r.management = false
	r.opening = ""
	if err != nil {
		var lost *Unconfirmed
		if errors.As(err, &lost) && op != "session_list" {
			r.blocked = true
		}
		var fault *Fault
		if errors.As(err, &fault) {
			if op == "session_list" && fault.Code == -32602 {
				return nil, ErrCursor
			}
			if fault.Code == -32002 {
				return nil, ErrSession
			}
		}
		return nil, err
	}
	if result.Kind() != '{' || r.ctx.Err() != nil || r.writer != v.Lease || c.accountView().Blocked {
		return nil, ErrStale
	}
	switch op {
	case "session_list":
		return r.pages.add(result, r.grant.Workspace, caps)
	case "session_close":
		r.closedSession = true
		for _, g := range r.mcp.grants {
			g.cancel()
		}
		c.mu.Lock()
		err := c.withdrawTerminals()
		c.mu.Unlock()
		if err != nil {
			return nil, err
		}
	case "session_delete":
		delete(r.pages.known, id)
	case "session_rename":
		var title struct {
			Value *string `json:"title"`
		}
		if json.Unmarshal(result, &title) != nil || title.Value == nil || !authText(*title.Value, 1024) {
			return nil, ErrProtocol
		}
		if r.pages != nil {
			if item, ok := r.pages.known[id]; ok {
				item.Title = *title.Value
				r.pages.known[id] = item
			}
		}
		return map[string]string{"title": *title.Value}, nil
	}
	return struct{}{}, nil
}

func (m *Manager) sessionInitial(v Viewer, actor string) (sessionSetup, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return sessionSetup{}, e
	}
	if r.session == "" || r.closedSession || r.process.conn.accountView().Blocked {
		return sessionSetup{}, ErrStale
	}
	return r.setup, nil
}

func (m *Manager) transfer(v Viewer, actor string) (Viewer, error) {
	m.mu.Lock()
	r, e := m.access(v.Binding, actor)
	if e != nil {
		m.mu.Unlock()
		return Viewer{}, e
	}
	if r.writer != "" && r.views[r.writer].After(m.cfg.Now()) && r.writer != v.Lease {
		m.mu.Unlock()
		return Viewer{}, ErrDenied
	}
	if r.writer == v.Lease {
		delete(r.views, v.Lease)
		r.writer = ""
	}
	next, e := m.attachLocked(v.Binding, actor)
	m.mu.Unlock()
	return next, e
}
