package acp

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/json/jsontext"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

type MCPStatus struct {
	Name        string   `json:"name"`
	Transport   string   `json:"transport"`
	Expires     int64    `json:"expires"`
	Declared    bool     `json:"declared"`
	Initialized bool     `json:"initialized"`
	Revoked     bool     `json:"revoked"`
	Issue       string   `json:"issue,omitempty"`
	Tools       []string `json:"tools"`
	Calls       int      `json:"calls"`
}

// An immutable server definition per approved name. The application can
// withdraw its own service without handing the agent its admin identity.
type mcpGrant struct {
	manager           *Manager
	run               *run
	epoch             uint64
	spec              mcpSpec
	key               string
	ctx               context.Context
	cancel            context.CancelFunc
	mu                sync.Mutex
	status            MCPStatus
	requests          map[string]context.CancelFunc
	seen              map[string]bool
	session, protocol string
	sse               *mcpSSE
	started           bool
	upstream          mcpUpstream
	tools             map[string]jsontext.Value
	limit             chan struct{}
}
type mcpBook struct {
	pending *mcpSelection
	ready   bool
	grants  []*mcpGrant
}

func (g *mcpGrant) issue(reason string) {
	g.mu.Lock()
	if !g.status.Revoked {
		g.status.Issue = reason
	}
	g.mu.Unlock()
}
func (g *mcpGrant) snapshot() MCPStatus {
	g.mu.Lock()
	defer g.mu.Unlock()
	out := g.status
	if g.ctx.Err() != nil && !out.Revoked {
		out.Revoked = true
		out.Issue = "expired"
	}
	return out
}
func (g *mcpGrant) revoke(reason string) {
	g.mu.Lock()
	if g.status.Revoked {
		g.mu.Unlock()
		return
	}
	g.status.Revoked = true
	g.status.Issue = reason
	g.cancel()
	up := g.upstream
	g.mu.Unlock()
	if up != nil {
		up.Close()
	}
}
func (g *mcpGrant) sameSource() bool {
	p := g.spec.public
	if p.Source == "host" {
		entries, e := g.manager.readMCPCatalog()
		if e != nil || entries[p.Name] == nil || mcpSourceRevision(g.run, "host", p.Name, entries[p.Name]) != p.Version {
			return false
		}
	}
	if g.spec.local != nil {
		if g.spec.local.recheck() != nil {
			return false
		}
	}
	return true
}
func (g *mcpGrant) current(tool bool) bool {
	if g.ctx.Err() != nil {
		return false
	}
	r := g.run
	m := g.manager
	m.mu.Lock()
	c := r.process.conn
	c.mu.Lock()
	current := m.jobs[r.chat] == r && !m.closed && !r.closedSession && !r.blocked && r.workspaceCurrent() && c.auth.pinned &&
		!c.auth.blocked && g.epoch == c.auth.epoch && (!tool || r.session != "")
	c.mu.Unlock()
	m.mu.Unlock()
	if !current {
		return false
	}
	if !g.sameSource() {
		g.revoke("changed")
		return false
	}
	return g.ctx.Err() == nil
}

func (m *Manager) mcpOwner(q localRequest, actor string) (*run, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(q.Viewer, actor)
	if e != nil {
		return nil, e
	}
	if !r.needsMCP() || r.closedSession || r.blocked || !r.workspaceCurrent() || !r.grant.Write || !r.grant.Decide || r.writer != q.Viewer.Lease {
		return nil, ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if !c.auth.pinned || c.auth.blocked {
		return nil, ErrAccount
	}
	return r, nil
}
func (m *Manager) mcpOperation(ctx context.Context, op string, q localRequest, actor string) (any, error) {
	r, e := m.mcpOwner(q, actor)
	if e != nil {
		return nil, e
	}
	switch op {
	case "mcp_list", "mcp_review":
		menu, pending, e := m.mcpSelection(ctx, r, q, op)
		if e != nil {
			return nil, e
		}
		m.mu.Lock()
		defer m.mu.Unlock()
		current, e := m.viewer(q.Viewer, actor)
		if e != nil || current != r || r.writer != q.Viewer.Lease || r.session != "" || r.mcp.ready || r.management {
			return nil, ErrStale
		}
		r.mcp.pending = pending
		return menu, nil
	case "mcp_apply":
		if !q.Trust {
			return nil, ErrDenied
		}
		m.mu.Lock()
		p := r.mcp.pending
		r.mcp.pending = nil
		m.mu.Unlock()
		if p == nil || p.view != q.Viewer || p.Menu.Expires <= time.Now().UnixMilli() || p.Menu.Review != q.MCP.Review {
			return nil, ErrStale
		}
		if e = m.activateMCP(r, p); e != nil {
			return nil, e
		}
		if r.grant.Purpose == "history" {
			return map[string]bool{"directory": true}, nil
		}
		sid, e := m.createSession(ctx, q.Viewer, r.grant)
		if e != nil {
			r.cancel()
			return nil, e
		}
		return map[string]string{"session": sid}, nil
	case "mcp_status", "mcp_revoke":
		m.mu.Lock()
		list := r.mcp.grants
		m.mu.Unlock()
		out := []MCPStatus{}
		found := false
		for _, g := range list {
			if op == "mcp_revoke" && g.spec.public.Name == q.MCP.Name {
				if !q.Trust {
					return nil, ErrDenied
				}
				found = true
				g.revoke("revoked")
			}
			if !g.sameSource() {
				g.revoke("changed")
			}
			out = append(out, g.snapshot())
		}
		if op == "mcp_revoke" && !found {
			return nil, ErrStale
		}
		return map[string]any{"servers": out}, nil
	}
	return nil, ErrDenied
}

func (m *Manager) activateMCP(r *run, p *mcpSelection) error {
	for _, s := range p.plans {
		g := mcpGrant{manager: m, run: r, spec: s}
		if !g.sameSource() {
			return ErrMCP
		}
		if s.local != nil {
			hash, e := fingerprint(s.local.spec.Program, s.local.binary)
			if e != nil || hash != s.public.Digest {
				return ErrMCP
			}
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	current, e := m.viewer(p.view, r.grant.Actor)
	if e != nil || current != r || r.writer != p.view.Lease || r.closedSession || !r.workspaceCurrent() || r.mcp.ready || r.session != "" || r.management {
		return ErrStale
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if !c.auth.pinned || c.auth.blocked || c.auth.epoch != p.epoch {
		return ErrAccount
	}
	r.mcp.ready = true
	for _, s := range p.plans {
		if !mcpAllows(c.peer, s.public.Transport) {
			return ErrMCP
		}
		end := time.Now().Add(time.Duration(p.Menu.Minutes) * time.Minute)
		ctx, cancel := context.WithDeadline(r.ctx, end)
		g := &mcpGrant{manager: m, run: r, spec: s, epoch: p.epoch, ctx: ctx, cancel: cancel, key: rand.Text() + rand.Text(),
			status:   MCPStatus{Name: s.public.Name, Transport: s.public.Transport, Expires: end.UnixMilli()},
			requests: make(map[string]context.CancelFunc), seen: make(map[string]bool), limit: make(chan struct{}, 8)}
		r.mcp.grants = append(r.mcp.grants, g)
		c.mcpGrants = append(c.mcpGrants, g)
		if s.app != "" {
			if c.mcpTools == nil {
				c.mcpTools = map[string]*mcpGrant{}
			}
			c.mcpTools[s.app] = g
		}
		m.all.Go(func() {
			// Long-lived grants notice disabling or rotation even before
			// another tool call. Per-request checks also fence new work.
			ticker := time.NewTicker(5 * time.Second)
			defer ticker.Stop()
			for {
				select {
				case <-ctx.Done():
					g.revoke("expired")
					return
				case <-ticker.C:
					if !g.sameSource() || !r.workspaceCurrent() {
						g.revoke("changed")
						return
					}
				}
			}
		})
	}
	return nil
}

func (m *Manager) mcpDeclarations(r *run) ([]any, error) {
	out := []any{}
	if !r.needsMCP() {
		return out, nil
	}
	if !r.mcp.ready {
		return nil, ErrMCP
	}
	for _, g := range r.mcp.grants {
		if g.ctx.Err() != nil || !g.sameSource() {
			return nil, ErrMCP
		}
		w := mcpWire(g.spec.public, r.dialect, m.cfg.MCPAddress, g.key)
		if w == nil {
			return nil, ErrMCP
		}
		out = append(out, w)
	}
	return out, nil
}

func (m *Manager) mcpGrant(key string) *mcpGrant {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, r := range m.jobs {
		for _, g := range r.mcp.grants {
			if subtle.ConstantTimeCompare([]byte(key), []byte(g.key)) == 1 {
				return g
			}
		}
	}
	return nil
}

// Configure the existing full bridge before serving. No new listener or
// general-purpose application header is available to an MCP peer.
func (s *Local) SetMCPEndpoint(bind, port string) {
	ip := net.ParseIP(bind)
	p, e := strconv.Atoi(port)
	if !s.cfg.Full || !ip.IsLoopback() || e != nil || p <= 0 || p > 65535 {
		return
	}
	s.cfg.MCPAddress = "http://" + net.JoinHostPort(ip.String(), port) + mcpPath
}
func (s *Local) ServeMCP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	host, _, _ := net.SplitHostPort(r.RemoteAddr)
	s.mu.Lock()
	m := s.manager
	address := s.cfg.MCPAddress
	ok := !s.closed && s.cfg.Full
	s.mu.Unlock()
	endpoint, _ := url.Parse(address)
	auth := r.Header.Values("Authorization")
	if !ok || m == nil || address == "" || endpoint == nil || r.Host != endpoint.Host || !net.ParseIP(host).IsLoopback() ||
		len(auth) != 1 || !strings.HasPrefix(auth[0], "Bearer ") || len(r.Header.Values("Origin")) != 0 ||
		len(r.Header.Values("Forwarded")) != 0 || len(r.Header.Values("X-Forwarded-For")) != 0 || r.URL.RawPath != "" {
		w.WriteHeader(403)
		return
	}
	g := m.mcpGrant(strings.TrimPrefix(auth[0], "Bearer "))
	if g == nil || !g.current(false) {
		w.WriteHeader(403)
		return
	}
	if r.URL.Path == mcpPath+"/sse" && g.spec.public.Transport == "sse" {
		g.serveSSE(w, r)
		return
	}
	if r.URL.Path != mcpPath || r.URL.RawQuery != "" || g.spec.public.Transport == "sse" {
		w.WriteHeader(404)
		return
	}
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", "POST")
		w.WriteHeader(405)
		return
	}
	g.serveMessage(w, r, nil)
}
