package acp

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"maps"
	"net"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"gemini-server/pkg/config"
)

var ErrMCP = errors.New("MCP selection is missing or has changed")

const mcpPath = "/api/acp/mcp"
const mcpVersion = "2025-11-25"

var mcpName = regexp.MustCompile(`^[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}$`)
var mcpToolName = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,128}$`)
var mcpHeaderName = regexp.MustCompile(`^[a-zA-Z0-9_-]{1,120}$`)

type MCPChoice struct {
	Name        string            `json:"name"`
	Version     string            `json:"version"`
	Allow       []string          `json:"allow,omitempty"`
	Credentials map[string]string `json:"credentials,omitempty"`
}
type MCPRequest struct {
	Custom  map[string]jsontext.Value `json:"custom,omitempty"`
	Choices []MCPChoice               `json:"choices,omitempty"`
	Minutes int                       `json:"minutes,omitempty"`
	Review  string                    `json:"review,omitempty"`
	Name    string                    `json:"name,omitempty"`
}
type MCPCandidate struct {
	Name      string         `json:"name"`
	Source    string         `json:"source"`
	Transport string         `json:"transport"`
	Program   string         `json:"program,omitempty"`
	Digest    string         `json:"digest,omitempty"`
	Cwd       string         `json:"cwd,omitempty"`
	Args      []string       `json:"args,omitempty"`
	Endpoint  string         `json:"endpoint,omitempty"`
	Fields    []string       `json:"fields,omitempty"`
	Private   []string       `json:"private,omitempty"`
	Allow     []string       `json:"allow,omitempty"`
	Exclude   []string       `json:"exclude,omitempty"`
	Version   string         `json:"version"`
	Issue     string         `json:"issue,omitempty"`
	Transfer  jsontext.Value `json:"transfer,omitzero"`
}

type MCPMenu struct {
	Host      string         `json:"host"`
	Account   string         `json:"account"`
	Workspace string         `json:"workspace"`
	Dialect   int            `json:"dialect"`
	Servers   []MCPCandidate `json:"servers"`
	Issue     string         `json:"issue,omitempty"`
	Review    string         `json:"review,omitempty"`
	Expires   int64          `json:"expires,omitempty"`
	Minutes   int            `json:"minutes,omitempty"`
}

type mcpDefinition struct {
	Type        string            `json:"type"`
	Command     string            `json:"command"`
	Args        []string          `json:"args"`
	Env         map[string]string `json:"env"`
	URL         string            `json:"url"`
	LegacyURL   string            `json:"serverUrl"`
	Headers     map[string]string `json:"headers"`
	Disabled    bool              `json:"disabled"`
	Cwd         string            `json:"cwd"`
	Exclude     []string          `json:"disabledTools"`
	AlsoExclude []string          `json:"excludeTools"`
	Allow       []string          `json:"includeTools"`
}
type mcpSpec struct {
	public MCPCandidate
	def    mcpDefinition
	ip     string
	local  *plan
	app    string
}
type mcpSelection struct {
	Menu  MCPMenu
	plans []mcpSpec
	view  Viewer
	epoch uint64
}

func (r *run) needsMCP() bool {
	p := r.profile.spec.Settings
	return p != nil && p.Policies["mcp"] && (r.grant.Purpose == "chat" || r.grant.Purpose == "history")
}

func mcpAllows(peer Peer, kind string) bool {
	if peer.Version == 1 {
		return kind == "stdio" || (kind == "http" || kind == "sse") && peer.Supports("mcpCapabilities."+kind)
	}
	return peer.Version == 2 && (kind == "stdio" || kind == "http") && peer.Supports("session.mcp."+kind)
}
func mcpValidNames(names []string) bool {
	if len(names) > 256 {
		return false
	}
	seen := map[string]bool{}
	for _, name := range names {
		if seen[name] || !mcpToolName.MatchString(name) {
			return false
		}
		seen[name] = true
	}
	return true
}
func (m *Manager) readMCPCatalog() (map[string]jsontext.Value, error) {
	if m.cfg.MCPHome == "" {
		return nil, nil
	}
	data, _, e := config.ReadMCP(m.cfg.MCPHome)
	var catalog struct {
		Servers map[string]jsontext.Value `json:"mcpServers"`
	}
	if e != nil || len(data) > 2<<20 || !validJSON(data) || json.Unmarshal(data, &catalog) != nil || len(catalog.Servers) > 256 {
		return nil, ErrMCP
	}
	return catalog.Servers, nil
}
func mcpSourceRevision(r *run, source, name string, b jsontext.Value) string {
	return hashKey(r.secret, source, name, string(b))
}

func mcpRecursive(raw string) bool {
	if strings.Contains(raw, "\\") {
		return true
	}
	u, e := url.Parse(raw)
	if e != nil {
		return true
	}
	if !strings.EqualFold(u.Hostname(), "localhost") && !net.ParseIP(u.Hostname()).IsLoopback() {
		return false
	}
	// These app services require their own identities. Never forward a
	// general Android, browser, Teams, Jarvis or bridge credential.
	switch strings.TrimSuffix(strings.ToLower(u.Path), "/") {
	case "/android", "/browser", "/extension_developer", "/google_flow", "/jarvis", "/language", "/mini_app_developer", "/network", "/notes", "/pet", "/team", "/terminal", "/theme", "/agent", "/antigem":
		return true
	}
	return strings.HasPrefix(strings.ToLower(u.Path), "/api/")
}
func mcpURL(raw string) (*url.URL, error) {
	u, e := url.Parse(raw)
	if e != nil || len(raw) > 4096 || u.Scheme != "http" && u.Scheme != "https" || u.Opaque != "" || u.Hostname() == "" || u.User != nil ||
		u.Fragment != "" || u.RawQuery != "" || u.ForceQuery || u.RawPath != "" || secretPattern.MatchString(raw) || !authText(raw, 4096) {
		return nil, ErrMCP
	}
	if u.Scheme == "http" && u.Hostname() != "localhost" && !net.ParseIP(u.Hostname()).IsLoopback() {
		return nil, ErrMCP
	}
	return u, nil
}
func mcpUnsafeKey(key string, header bool) bool {
	k := strings.ToUpper(key)
	if strings.HasPrefix(k, "X-AG") || strings.HasPrefix(k, "ANTIGEM_") || strings.HasPrefix(k, "ANTI_GEM_") {
		return true
	}
	if header {
		switch k {
		case "ORIGIN", "HOST", "REFERER", "FORWARDED", "X-DEVICE-ID", "MCP-SESSION-ID", "MCP-PROTOCOL-VERSION", "CONTENT-LENGTH", "CONTENT-TYPE", "TRANSFER-ENCODING", "CONNECTION", "COOKIE", "SET-COOKIE", "PROXY-AUTHORIZATION", "UPGRADE", "TE":
			return true
		}
		return !mcpHeaderName.MatchString(key) || strings.HasPrefix(k, "X-FORWARDED-")
	}
	return !safeName(key) || strings.HasPrefix(k, "LD_") || strings.HasPrefix(k, "DYLD_") || slices.Contains([]string{"BASH_ENV", "ENV", "NODE_OPTIONS", "PYTHONPATH", "RUBYOPT", "JAVA_TOOL_OPTIONS", "COMSPEC"}, k)
}
func mcpDefinitionFor(r *run, peer Peer, source, name string, raw jsontext.Value) mcpSpec {
	spec := mcpSpec{public: MCPCandidate{Name: name, Source: source, Version: mcpSourceRevision(r, source, name, raw)}}
	p := &spec.public
	d := &spec.def
	fail := func(code string) mcpSpec { p.Issue = code; return spec }
	if !mcpName.MatchString(name) || len(raw) > 65536 || raw.Kind() != '{' || json.Unmarshal(raw, d) != nil {
		return fail("invalid")
	}
	if strings.HasPrefix(strings.ToLower(name), "antigem-") || name == "antigem_agent_manager" ||
		strings.HasSuffix(d.URL, AgentManagerPath) || strings.HasSuffix(d.LegacyURL, AgentManagerPath) {
		return fail("recursive")
	}
	if d.Disabled {
		return fail("disabled")
	}
	if d.URL != "" && d.LegacyURL != "" {
		return fail("duplicate")
	}
	if d.URL == "" {
		d.URL = d.LegacyURL
	}
	p.Transport = d.Type
	if p.Transport == "" {
		if d.URL != "" {
			p.Transport = "http"
		} else {
			p.Transport = "stdio"
		}
	}
	if !mcpAllows(peer, p.Transport) {
		return fail("transport")
	}
	p.Exclude = append(slices.Clone(d.Exclude), d.AlsoExclude...)
	p.Allow = d.Allow
	if !mcpValidNames(p.Exclude) || !mcpValidNames(p.Allow) {
		return fail("invalid")
	}
	fields := d.Env
	if p.Transport == "stdio" {
		if d.Command == "" || d.URL != "" || len(d.Headers) > 0 || len(d.Args) > 128 || !authText(d.Command, 4096) || secretPattern.MatchString(d.Command) {
			return fail("invalid")
		}
		p.Program = d.Command
		p.Cwd = r.grant.Workspace
		if d.Cwd != "" {
			p.Cwd = d.Cwd
		}
		for _, arg := range d.Args {
			if !authText(arg, 8192) || secretPattern.MatchString(arg) || strings.HasPrefix(arg, "-") && sensitiveName.MatchString(arg) {
				return fail("credential")
			}
			if arg == "--acp-mcp" || arg == "--acp-fixture" {
				return fail("recursive")
			}
		}
		p.Args = d.Args
	} else {
		if d.Command != "" || len(d.Args) > 0 || d.Cwd != "" || len(d.Env) > 0 {
			return fail("invalid")
		}
		if _, e := mcpURL(d.URL); e != nil {
			return fail("invalid")
		}
		if mcpRecursive(d.URL) {
			return fail("recursive")
		}
		p.Endpoint = d.URL
		fields = d.Headers
	}
	if len(fields) > 64 {
		return fail("invalid")
	}
	seen := map[string]bool{}
	for key, value := range fields {
		lower := strings.ToLower(key)
		if seen[lower] {
			return fail("duplicate")
		}
		if mcpUnsafeKey(key, p.Transport != "stdio") || !authText(value, 8192) || strings.ContainsAny(value, "\n\r") {
			return fail("recursive")
		}
		seen[lower] = true
		p.Fields = append(p.Fields, key)
		if sensitiveName.MatchString(key) || secretPattern.MatchString(value) || strings.Contains(value, "${") || value == "" || strings.HasSuffix(lower, "key") {
			p.Private = append(p.Private, key)
			// Never transfer the original login value to a new application.
			fields[key] = ""
		}
	}
	slices.Sort(p.Fields)
	slices.Sort(p.Private)
	return spec
}

func (m *Manager) mcpSources(r *run, peer Peer, custom map[string]jsontext.Value) (map[string]mcpSpec, string) {
	merged := map[string]mcpSpec{}
	all, e := m.readMCPCatalog()
	issue := ""
	if e != nil {
		issue = "config"
	}
	for name, raw := range all {
		if !mcpName.MatchString(name) {
			issue = "config"
			continue
		}
		merged[name] = mcpDefinitionFor(r, peer, "host", name, raw)
	}
	for name, raw := range custom {
		if !mcpName.MatchString(name) {
			issue = "invalid"
			continue
		}
		item := mcpDefinitionFor(r, peer, "session", name, raw)
		if _, exists := merged[name]; exists {
			item.public.Issue = "duplicate"
		}
		merged[name] = item
	}
	kind := "http"
	if !mcpAllows(peer, kind) {
		kind = "stdio"
	}
	for _, service := range []struct{ name, tool, policy string }{
		{"status", "session_status", "mcp"}, {"read", "read_text_file", "filesRead"}, {"write", "write_text_file", "filesWrite"}, {"command", "run_command", "terminal"},
	} {
		name := "antigem-" + service.name
		view := MCPCandidate{Name: name, Transport: kind, Source: "app", Allow: []string{service.tool}, Version: mcpSourceRevision(r, "app", name, nil)}
		switch {
		case !mcpAllows(peer, kind):
			view.Issue = "transport"
		case r.profile.spec.Settings == nil || !r.profile.spec.Settings.Policies[service.policy] || service.name == "command" && !terminalSupported():
			view.Issue = "permission"
		}
		if _, exists := merged[name]; exists {
			view.Issue = "duplicate"
		}
		merged[name] = mcpSpec{public: view, app: service.tool}
	}
	return merged, issue
}

func mcpConnect(ctx context.Context, endpoint, local string) (string, string) {
	u, e := mcpURL(endpoint)
	if e != nil {
		return "", "invalid"
	}
	own, _ := url.Parse(local)
	port := u.Port()
	if port == "" {
		port = map[string]string{"https": "443", "http": "80"}[u.Scheme]
	}
	hosts, e := net.DefaultResolver.LookupIPAddr(ctx, u.Hostname())
	if e != nil {
		return "", "unreachable"
	}
	for _, ip := range hosts {
		if ip.IP.IsLoopback() && (own != nil && own.Port() == port || !strings.EqualFold(u.Hostname(), "localhost") && !net.ParseIP(u.Hostname()).IsLoopback()) {
			return "", "recursive"
		}
		if ip.IP.IsUnspecified() || ip.IP.IsLinkLocalUnicast() || ip.IP.IsMulticast() || u.Scheme == "http" && !ip.IP.IsLoopback() {
			continue
		}
		addr := net.JoinHostPort(ip.String(), port)
		dial := net.Dialer{Timeout: 2 * time.Second}
		conn, e := dial.DialContext(ctx, "tcp", addr)
		if e != nil {
			continue
		}
		if u.Scheme == "https" {
			secure := tls.Client(conn, &tls.Config{ServerName: u.Hostname(), MinVersion: tls.VersionTLS12})
			e = secure.HandshakeContext(ctx)
		}
		conn.Close()
		if e == nil {
			return addr, ""
		}
	}
	return "", "unreachable"
}
func mcpCheck(ctx context.Context, r *run, s *mcpSpec, pick MCPChoice, address string) string {
	p := &s.public
	if p.Issue != "" {
		return p.Issue
	}
	if pick.Version != p.Version {
		return "changed"
	}
	if !mcpValidNames(pick.Allow) {
		return "invalid"
	}
	for _, name := range pick.Allow {
		if slices.Contains(p.Exclude, name) || len(p.Allow) > 0 && !slices.Contains(p.Allow, name) {
			return "partial"
		}
	}
	if len(pick.Allow) > 0 {
		p.Allow = slices.Clone(pick.Allow)
	}
	if len(pick.Credentials) != len(p.Private) {
		return "credential"
	}
	for _, key := range p.Private {
		value := pick.Credentials[key]
		if value == "" || !authText(value, 8192) || strings.ContainsAny(value, "\r\n") {
			return "credential"
		}
		if p.Transport == "stdio" {
			s.def.Env[key] = value
		} else {
			s.def.Headers[key] = value
		}
	}
	if address == "" {
		return "transport"
	}
	if s.app == "" {
		if p.Transport == "stdio" {
			roots := append([]string{r.grant.Workspace}, r.roots()...)
			if _, e := r.fileRoot(p.Cwd, roots); e != nil || protectedFile(p.Cwd, false) {
				return "invalid"
			}
			program, e := terminalBinary(p.Program, p.Cwd, os.Getenv("PATH"))
			if e != nil {
				return "launch"
			}
			self, e := os.Executable()
			if e != nil {
				return "launch"
			}
			origin, e := os.Stat(self)
			target, err := os.Stat(program)
			if e != nil || err != nil || os.SameFile(origin, target) || os.SameFile(target, r.profile.binary) {
				return "recursive"
			}
			env := maps.Clone(s.def.Env)
			if env == nil {
				env = map[string]string{}
			}
			for _, k := range []string{"PATH", "HOME", "SYSTEMROOT", "TEMP", "TMP", "TMPDIR", "LANG", "USERPROFILE", "PREFIX"} {
				if _, ok := env[k]; !ok {
					if value := os.Getenv(k); value != "" && !secretPattern.MatchString(value) {
						env[k] = value
						p.Fields = append(p.Fields, k)
					}
				}
			}
			slices.Sort(p.Fields)
			launch := Launch{Program: program, Args: p.Args, Env: env, Workspace: p.Cwd, Profile: r.grant.Profile, Account: r.grant.Account, Revision: r.grant.Revision, Preference: Stable}
			local, e := prepare(launch)
			if e != nil {
				return "launch"
			}
			s.local = &local
			p.Program = program
			p.Digest = local.review.SHA256
		} else {
			probe, stop := context.WithTimeout(ctx, 4*time.Second)
			defer stop()
			var issue string
			s.ip, issue = mcpConnect(probe, p.Endpoint, address)
			if issue != "" {
				return issue
			}
		}
	}
	wire := mcpWire(*p, r.dialect, address, "[private service grant]")
	if wire == nil {
		return "transport"
	}
	p.Transfer = encode(wire)
	return ""
}

func mcpWire(p MCPCandidate, dialect int, address, key string) map[string]any {
	v := map[string]any{"name": p.Name}
	if p.Transport != "stdio" || dialect == 2 {
		v["type"] = p.Transport
	}
	if p.Transport == "stdio" {
		program, e := os.Executable()
		if e != nil {
			return nil
		}
		program, e = filepath.EvalSymlinks(program)
		if e != nil || !filepath.IsAbs(program) {
			return nil
		}
		v["command"] = program
		v["args"] = []string{"--acp-mcp"}
		v["env"] = []terminalVariable{{"ANTIGEM_MCP_ADDRESS", address}, {"ANTIGEM_MCP_GRANT", key}}
	} else {
		if p.Transport == "sse" {
			address += "/sse"
		}
		v["url"] = address
		v["headers"] = []terminalVariable{{"Authorization", "Bearer " + key}}
	}
	return v
}

func (m *Manager) mcpSelection(ctx context.Context, r *run, q localRequest, op string) (MCPMenu, *mcpSelection, error) {
	menu := MCPMenu{Host: m.journal.host, Workspace: r.grant.Workspace, Account: r.grant.Account, Dialect: r.dialect}
	req := q.MCP
	if len(req.Custom) > 32 || len(req.Choices) > 16 {
		return menu, nil, ErrCapacity
	}
	c := r.process.conn
	c.mu.Lock()
	epoch, peer, valid := c.auth.epoch, c.peer, c.auth.pinned && !c.auth.blocked
	c.mu.Unlock()
	if !valid || !r.needsMCP() {
		return menu, nil, ErrDenied
	}
	rows, issue := m.mcpSources(r, peer, req.Custom)
	menu.Issue = issue
	if op == "mcp_list" {
		for _, name := range sortedMap(rows) {
			menu.Servers = append(menu.Servers, rows[name].public)
		}
		return menu, nil, nil
	}
	if !q.Trust || req.Minutes < 1 || req.Minutes > 120 {
		return menu, nil, ErrDenied
	}
	selection := &mcpSelection{view: q.Viewer, epoch: epoch}
	menu.Minutes = req.Minutes
	seen := map[string]bool{}
	bad := false
	if issue != "" && len(req.Choices) > 0 {
		bad = true
	}
	deadline, stop := context.WithTimeout(ctx, 22*time.Second)
	defer stop()
	for _, pick := range req.Choices {
		s, ok := rows[pick.Name]
		switch {
		case seen[pick.Name]:
			s.public.Issue = "duplicate"
		case !ok:
			s.public = MCPCandidate{Name: pick.Name, Source: "session", Issue: "changed"}
		default:
			s.public.Issue = mcpCheck(deadline, r, &s, pick, m.cfg.MCPAddress)
		}
		seen[pick.Name] = true
		if s.public.Issue != "" {
			bad = true
		}
		menu.Servers = append(menu.Servers, s.public)
		selection.plans = append(selection.plans, s)
	}
	if bad {
		return menu, nil, nil
	}
	menu.Review = rand.Text()
	menu.Expires = time.Now().Add(2 * time.Minute).UnixMilli()
	selection.Menu = menu
	return menu, selection, nil
}
