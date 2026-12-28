package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"net"
	"net/url"
	"slices"
	"strings"
	"time"
)

var ErrAccount = errors.New("ACP account changed")

type Account struct {
	Label        string `json:"label"`
	Name         string `json:"name,omitempty"`
	Email        string `json:"email,omitempty"`
	Description  string `json:"description,omitempty"`
	Organization string `json:"organization,omitempty"`
	Active       bool   `json:"active,omitempty"`
}
type AuthStatus struct {
	State    string    `json:"state"`
	Accounts []Account `json:"accounts"`
}

type AuthMethod struct {
	ID          string   `json:"id"`
	Name        string   `json:"name"`
	Description string   `json:"description,omitempty"`
	Type        string   `json:"type"`
	Args        []string `json:"args,omitempty"`
	Keys        []string `json:"keys,omitempty"`
	env         map[string]string
}

type BrowserRequest struct {
	Ticket    string `json:"ticket"`
	URL       string `json:"url"`
	Host      string `json:"host"`
	Message   string `json:"message"`
	id, owner string
	claimed   bool
}

type AccountView struct {
	Snapshot uint64 `json:"snapshot"`
	AuthStatus
	Epoch     uint64          `json:"epoch"`
	CanStatus bool            `json:"canStatus"`
	CanLogout bool            `json:"canLogout"`
	Methods   []AuthMethod    `json:"methods"`
	Blocked   bool            `json:"blocked"`
	Busy      bool            `json:"busy"`
	Browser   *BrowserRequest `json:"browser,omitzero"`
	Terminal  *LoginScreen    `json:"terminal,omitzero"`
}

// Owned under Conn.mu so an identity change is ordered against both wire
// requests and pending answers. Display fields are not account credentials.
type authBook struct {
	sequence              uint64
	status                AuthStatus
	methods               []AuthMethod
	epoch                 uint64
	pinned, blocked, busy bool
	cancel                context.CancelFunc
	urls                  map[string]string
}

func authText(value string, max int) bool {
	return len(value) <= max && !strings.ContainsAny(value, "\x00\u001b\u202d\u202e\u2066\u2067\u2068\u2069")
}

func authMethods(peer Peer) ([]AuthMethod, error) {
	if len(peer.AuthMethods) == 0 || peer.AuthMethods.Kind() == 'n' {
		return nil, nil
	}
	var raw []jsontext.Value
	if json.Unmarshal(peer.AuthMethods, &raw) != nil || len(raw) > 64 {
		return nil, ErrProtocol
	}
	var result []AuthMethod
	seen := map[string]bool{}
	for _, item := range raw {
		var desc struct {
			ID          string  `json:"id"`
			MethodID    string  `json:"methodId"`
			Type        *string `json:"type"`
			Name        string  `json:"name"`
			Description string  `json:"description"`
		}
		if json.Unmarshal(item, &desc) != nil {
			return nil, ErrProtocol
		}
		m := AuthMethod{Name: desc.Name, Description: desc.Description, ID: desc.ID}
		if peer.Version == 2 {
			m.ID = desc.MethodID
		}
		if desc.Type != nil {
			m.Type = *desc.Type
		} else if peer.Version == 1 {
			m.Type = "agent"
		}
		if m.ID == "" || m.Type == "" || m.Name == "" || !authText(m.ID, 256) || !authText(m.Name, 256) ||
			!authText(m.Description, 4096) || !authText(m.Type, 128) || seen[m.ID] {
			return nil, ErrProtocol
		}
		seen[m.ID] = true
		if m.Type == "terminal" {
			var params struct {
				Args []string       `json:"args"`
				Env  jsontext.Value `json:"env"`
			}
			if json.Unmarshal(item, &params) != nil || len(params.Args) > 128 {
				return nil, ErrProtocol
			}
			m.Args = params.Args
			for _, arg := range m.Args {
				if !authText(arg, 2048) || secretPattern.MatchString(arg) {
					return nil, ErrProtocol
				}
			}
			m.env = map[string]string{}
			if len(params.Env) != 0 && params.Env.Kind() != 'n' {
				if peer.Version == 1 {
					if params.Env.Kind() != '{' || json.Unmarshal(params.Env, &m.env) != nil {
						return nil, ErrProtocol
					}
				} else {
					var pairs []struct {
						Name  string  `json:"name"`
						Value *string `json:"value"`
					}
					if params.Env.Kind() != '[' || json.Unmarshal(params.Env, &pairs) != nil {
						return nil, ErrProtocol
					}
					for _, pair := range pairs {
						if _, ok := m.env[pair.Name]; ok || pair.Value == nil {
							return nil, ErrProtocol
						}
						m.env[pair.Name] = *pair.Value
					}
				}
			}
			if len(m.env) > 128 {
				return nil, ErrProtocol
			}
			for k, v := range m.env {
				if !safeName(k) || len(v) > 8192 || strings.ContainsRune(v, 0) {
					return nil, ErrProtocol
				}
			}
			m.Keys = sortedMap(m.env)
		}
		result = append(result, m)
	}
	return result, nil
}

func decodeStatus(raw jsontext.Value) (AuthStatus, error) {
	var s AuthStatus
	if json.Unmarshal(raw, &s) != nil || len(s.Accounts) > 64 {
		return s, ErrProtocol
	}
	switch s.State {
	case "authenticated", "unauthenticated", "not_required", "unknown":
	default:
		return s, ErrProtocol
	}
	for _, a := range s.Accounts {
		if a.Label == "" || !authText(a.Label, 512) || !authText(a.Description, 2048) || !authText(a.Organization, 512) ||
			!authText(a.Name, 512) || !authText(a.Email, 512) {
			return AuthStatus{}, ErrProtocol
		}
	}
	return s, nil
}

func (c *Conn) accountChange(next AuthStatus, force bool) error {
	b := &c.auth
	changed := force || b.status.State != next.State || !slices.Equal(b.status.Accounts, next.Accounts)
	b.status = next
	if changed {
		b.epoch++
	}
	if changed && b.pinned {
		if !b.blocked && c.onAccountChange != nil {
			go c.onAccountChange()
		}
		b.blocked = true
		c.terminals.stop()
		for _, g := range c.mcpGrants {
			g.cancel()
		}
		if c.activity != nil && c.activity.prompt != nil && !c.activity.prompt.delivered {
			c.activity.prompt.outcome <- "unconfirmed"
			c.activity.prompt.delivered = true
		}
		for key, cb := range c.incoming {
			if cb.browser == nil {
				if err := c.cancelCallback(key); err != nil {
					return err
				}
			}
		}
	}
	// The replay log must not duplicate personal account data or retain URLs.
	c.emit(Event{Kind: "notification", Method: "auth/status_update", Params: encode(map[string]any{
		"state": next.State, "epoch": b.epoch, "blocked": b.blocked,
	})})
	return nil
}

func (c *Conn) updateAccount(raw jsontext.Value) error {
	next, e := decodeStatus(raw)
	if e != nil {
		return e
	}
	return c.accountChange(next, false)
}

func (c *Conn) accountView() AccountView {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.accountViewLocked()
}

// Order even equal-epoch snapshots, including a concurrent inspection while
// an external browser login transitions from busy to complete.
func (c *Conn) accountViewLocked() AccountView {
	c.auth.sequence++
	v := AccountView{Snapshot: c.auth.sequence, AuthStatus: c.auth.status, Methods: c.auth.methods, Epoch: c.auth.epoch, Blocked: c.auth.blocked,
		CanStatus: c.peer.permits("auth/status"), CanLogout: c.peer.Version == 1 && c.peer.permits("logout") ||
			c.peer.Version == 2 && c.peer.permits("auth/logout"), Busy: c.auth.busy}
	for _, cb := range c.incoming {
		if cb.browser != nil && !cb.browser.claimed {
			copy := *cb.browser
			v.Browser = &copy
			break
		}
	}
	return v
}

// Only request-scoped authentication URLs can be serviced before a session.
// Keep the complete URL exclusively with the pending decision.
func secureBrowserTarget(raw string) (string, error) {
	if len(raw) > 4096 || !authText(raw, 4096) || strings.ContainsAny(raw, "\\ \t\n\r") {
		return "", ErrProtocol
	}
	u, e := url.Parse(raw)
	if e != nil || u.Scheme != "https" || u.Opaque != "" || u.User != nil || u.Host == "" || u.Port() != "" && u.Port() != "443" || u.Fragment != "" {
		return "", ErrProtocol
	}
	h := strings.ToLower(u.Hostname())
	if !strings.Contains(h, ".") || strings.Contains(h, "xn--") || net.ParseIP(h) != nil || strings.HasSuffix(h, ".") ||
		strings.HasSuffix(h, ".localhost") || strings.HasSuffix(h, ".internal") || strings.HasSuffix(h, ".local") ||
		h[len(h)-1] >= '0' && h[len(h)-1] <= '9' {
		return "", ErrProtocol
	}
	for _, part := range strings.Split(h, ".") {
		if len(part) == 0 || len(part) > 63 || part[0] == '-' || part[len(part)-1] == '-' {
			return "", ErrProtocol
		}
		for _, ch := range part {
			if !(ch >= 'a' && ch <= 'z' || ch >= '0' && ch <= '9' || ch == '-') {
				return "", ErrProtocol
			}
		}
	}
	for name := range u.Query() {
		if sensitiveName.MatchString(name) {
			return "", ErrProtocol
		}
	}
	return u.Host, nil
}

func (c *Conn) browserRequest(raw jsontext.Value, ticket string) (*BrowserRequest, error) {
	var q struct {
		Mode    string         `json:"mode"`
		ID      string         `json:"elicitationId"`
		Request jsontext.Value `json:"requestId"`
		Session jsontext.Value `json:"sessionId"`
		Tool    jsontext.Value `json:"toolCallId"`
		URL     string         `json:"url"`
		Message string         `json:"message"`
	}
	if json.Unmarshal(raw, &q) != nil || q.Mode != "url" || q.ID == "" || len(q.ID) > 256 || q.Message == "" || !authText(q.Message, 4096) ||
		q.Session != nil || q.Tool != nil || len(q.URL) > 4096 || strings.ContainsAny(q.URL, "\\ \t\n\r") {
		return nil, ErrProtocol
	}
	key, ok := keyOf(q.Request, c.peer.Version)
	parent := c.wait[key]
	if !ok || parent == nil || !parent.started || parent.method != "authenticate" && parent.method != "auth/login" || len(c.auth.urls) >= 64 {
		return nil, ErrProtocol
	}
	host, e := secureBrowserTarget(q.URL)
	if e != nil {
		return nil, e
	}
	if c.auth.urls == nil {
		c.auth.urls = map[string]string{}
	}
	if _, ok := c.auth.urls[q.ID]; ok {
		return nil, ErrProtocol
	}
	c.auth.urls[q.ID] = key
	return &BrowserRequest{Ticket: ticket, URL: q.URL, Host: host, Message: q.Message, id: q.ID, owner: key}, nil
}

func (c *Conn) browserDecision(ticket, action string) (any, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	for key, cb := range c.incoming {
		req := cb.browser
		if req == nil || req.Ticket != ticket || c.wait[req.owner] == nil {
			continue
		}
		switch action {
		case "open":
			if req.claimed {
				return nil, ErrStale
			}
			req.claimed = true
			return map[string]string{"url": req.URL}, nil
		case "accept":
			if !req.claimed {
				return nil, ErrDenied
			}
		case "decline", "cancel":
		default:
			return nil, ErrDenied
		}
		if action == "accept" {
			c.auth.urls[req.id] = ""
		} else {
			delete(c.auth.urls, req.id)
		}
		return struct{}{}, c.answer(key, cb, frame{ID: cb.id, Result: encode(map[string]string{"action": action})}, "answered")
	}
	return nil, ErrStale
}

func (c *Conn) closeAuthRequests(owner string) error {
	for key, cb := range c.incoming {
		if cb.browser != nil && cb.browser.owner == owner || cb.decision != nil && cb.decision.parent == owner {
			if err := c.cancelCallback(key); err != nil {
				return err
			}
		}
	}
	return nil
}

func (m *Manager) accountOwner(view Viewer, actor string) (*run, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(view, actor)
	if e != nil {
		return nil, e
	}
	if r.writer != view.Lease || !r.grant.Write || !r.workspaceCurrent() {
		return nil, ErrDenied
	}
	return r, nil
}

func (m *Manager) accountView(view Viewer, actor string) (AccountView, error) {
	r, e := m.accountOwner(view, actor)
	if e != nil {
		return AccountView{}, e
	}
	v := r.process.conn.accountView()
	r.loginMu.Lock()
	if r.login != nil {
		screen := r.login.snapshot()
		v.Terminal = &screen
	}
	r.loginMu.Unlock()
	return v, nil
}

func (m *Manager) authRPC(ctx context.Context, v Viewer, actor, op, methodID string, epoch uint64) (AccountView, error) {
	r, e := m.accountOwner(v, actor)
	if e != nil {
		return AccountView{}, e
	}
	c := r.process.conn
	c.mu.Lock()
	if op == "account_cancel" {
		if c.auth.cancel != nil {
			c.auth.cancel()
		}
		c.mu.Unlock()
		r.cancelLogin()
		return m.accountView(v, actor)
	}
	if c.auth.busy || epoch != c.auth.epoch || c.auth.blocked && op != "account_status" {
		c.mu.Unlock()
		return AccountView{}, ErrStale
	}
	method := "auth/status"
	params := encode(struct{}{})
	switch op {
	case "account_login":
		if c.auth.pinned || !slices.ContainsFunc(c.auth.methods, func(m AuthMethod) bool { return m.Type == "agent" && m.ID == methodID }) {
			c.mu.Unlock()
			return AccountView{}, ErrDenied
		}
		method = "authenticate"
		if r.dialect == 2 {
			method = "auth/login"
		}
		params = encode(map[string]string{"methodId": methodID})
	case "account_logout":
		method = "logout"
		if r.dialect == 2 {
			method = "auth/logout"
		}
	case "account_status":
	default:
		c.mu.Unlock()
		return AccountView{}, ErrDenied
	}
	if !c.peer.permits(method) {
		c.mu.Unlock()
		return AccountView{}, ErrDenied
	}
	task, cancel := context.WithTimeout(ctx, 10*time.Minute)
	c.auth.busy = true
	c.auth.cancel = cancel
	if op == "account_logout" {
		if err := c.accountChange(AuthStatus{State: "unknown"}, true); err != nil {
			c.mu.Unlock()
			cancel()
			c.stop(err)
			return AccountView{}, err
		}
	}
	c.mu.Unlock()
	stop := context.AfterFunc(r.ctx, cancel)
	released := false
	defer func() {
		stop()
		cancel()
		if released {
			return
		}
		c.mu.Lock()
		c.auth.busy = false
		c.auth.cancel = nil
		c.mu.Unlock()
	}()
	if op == "account_logout" {
		m.revokeRelated(r)
	}
	_, e = c.Do(task, Command{ContractVersion, v.Generation, method, params})
	if e != nil {
		return AccountView{}, e
	}
	if op != "account_status" && c.peer.permits("auth/status") {
		if _, e = c.Do(task, Command{ContractVersion, v.Generation, "auth/status", encode(struct{}{})}); e != nil {
			return AccountView{}, e
		}
	}
	c.mu.Lock()
	c.auth.busy = false
	c.auth.cancel = nil
	released = true
	view := c.accountViewLocked()
	c.mu.Unlock()
	return view, nil
}

func (m *Manager) revokeRelated(r *run) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, other := range m.jobs {
		if other == r || other.grant.Profile != r.grant.Profile || other.grant.Account != r.grant.Account {
			continue
		}
		other.cancel()
	}
	for id, p := range m.proposals {
		if p.grant.Profile == r.grant.Profile && p.grant.Account == r.grant.Account {
			delete(m.proposals, id)
		}
	}
}

func (m *Manager) bindAccount(v Viewer, actor string, epoch uint64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return e
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if r.writer != v.Lease || c.auth.epoch != epoch || c.auth.busy || c.auth.blocked || c.auth.pinned || c.auth.status.State == "unauthenticated" ||
		r.session != "" || !r.workspaceCurrent() || !r.grant.Write {
		return ErrAccount
	}
	c.auth.pinned = true
	return nil
}

func (m *Manager) initialAccount(ctx context.Context, v Viewer, a Authority) (AccountView, bool, error) {
	view, e := m.accountView(v, a.Actor)
	if e != nil {
		return view, false, e
	}
	if view.CanStatus {
		view, e = m.authRPC(ctx, v, a.Actor, "account_status", "", view.Epoch)
		if e != nil {
			return view, false, e
		}
	}
	needs := len(view.Methods) > 0 || view.CanStatus && view.State != "not_required" || len(view.Accounts) > 0
	if !needs {
		e = m.bindAccount(v, a.Actor, view.Epoch)
	}
	return view, needs, e
}

// A distinct, actor-checked surface for credentials and login. No general
// terminal, RPC passthrough, navigation helper or arbitrary environment.
func (s *Local) accountOperation(ctx context.Context, op string, q localRequest) (any, error) {
	m, e := s.open()
	if e != nil {
		return nil, e
	}
	r, e := m.accountOwner(q.Viewer, localActor)
	if e != nil {
		return nil, e
	}
	if r.grant.Purpose != "chat" && r.grant.Purpose != "history" {
		return nil, ErrDenied
	}
	if op != "account_inspect" && op != "account_status" && op != "account_terminal_review" && !q.Trust {
		return nil, ErrDenied
	}
	switch op {
	case "account_inspect":
		return m.accountView(q.Viewer, localActor)
	case "account_logout", "account_status", "account_login", "account_cancel":
		result, e := m.authRPC(ctx, q.Viewer, localActor, op, q.MethodID, q.AccountEpoch)
		if op == "account_logout" && e == nil {
			s.profiles.mu.Lock()
			for key := range s.profiles.secrets {
				if key[0] == r.grant.Profile && key[1] == r.grant.Account {
					delete(s.profiles.secrets, key)
				}
			}
			s.profiles.mu.Unlock()
		}
		return result, e
	case "account_terminal_review":
		return m.reviewTerminal(q.Viewer, localActor, q.MethodID, q.AccountEpoch)
	case "account_terminal_start":
		return struct{}{}, m.startTerminal(q.Viewer, localActor, q.Review)
	case "account_terminal_write":
		return struct{}{}, m.writeTerminal(q.Viewer, localActor, q.Text)
	case "account_url":
		return r.process.conn.browserDecision(q.Ticket, q.Choice)
	case "account_continue":
		return m.accountSession(ctx, q.Viewer, r.grant, q.AccountEpoch)
	}
	return nil, ErrDenied
}
