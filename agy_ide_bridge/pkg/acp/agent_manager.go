package acp

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	_ "embed"
	"encoding/hex"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// The setup assistant is a separate MCP audience. It may run before the
// requested ACP profile exists. It cannot use the local operator API, impersonate
// a viewer or approve its own request.
const AgentManagerPath = "/api/acp/agent-manager"
const skillURI = "antigem://agent-manager/SKILL.md"

//go:embed antigem-agent-manager/SKILL.md
var agentManagerSkill string

const managerInstructions = "Read agent_manager_guide before installing or repairing an ACP agent. Inspect this phone, submit one proposal, and check its status. Only the phone owner can authorize changes."

type managerExchange struct {
	Grants   map[string]string `json:"grants,omitempty"`
	Register bool            `json:"register,omitempty"`
	Ticket   string            `json:"ticket,omitempty"`
	Result   jsontext.Value    `json:"result,omitzero"`
}

type managerCall struct {
	Ticket string         `json:"ticket"`
	Caller string         `json:"caller"`
	Grant  string         `json:"grant"`
	Tool   string         `json:"tool"`
	Args   jsontext.Value `json:"args"`
	answer chan jsontext.Value
}

// Only the authenticated app can supply active preset fingerprints. The
// bridge never writes keys, proposals or results to disk. A disconnected
// controller can't accumulate invitations for later execution.
type agentController struct {
	mu      sync.Mutex
	grants  map[string]string
	expires time.Time
	pending map[string]*managerCall
	queue   chan *managerCall
}

func (a *agentController) exchange(ctx context.Context, q managerExchange) (any, error) {
	if q.Ticket != "" {
		a.mu.Lock()
		defer a.mu.Unlock()
		call := a.pending[q.Ticket]
		if call == nil || call.Grant != a.grants[call.Caller] || !time.Now().Before(a.expires) ||
			q.Result.Kind() != '{' || len(q.Result) > 64<<10 {
			return nil, ErrStale
		}
		delete(a.pending, q.Ticket)
		call.answer <- q.Result
		return struct{}{}, nil
	}
	if q.Grants == nil || len(q.Grants) > 5 {
		return nil, ErrDenied
	}
	seen := make(map[string]bool)
	for name, grant := range q.Grants {
		switch name {
		case "codex", "claude", "agy", "opencode", "dsh":
		default:
			return nil, ErrDenied
		}
		if b, err := hex.DecodeString(grant); err != nil || len(b) != sha256.Size || seen[grant] {
			return nil, ErrDenied
		}
		seen[grant] = true
	}
	a.mu.Lock()
	if a.queue == nil {
		a.queue = make(chan *managerCall, 8)
		a.pending = make(map[string]*managerCall)
	}
	a.grants = q.Grants
	for ticket, call := range a.pending {
		if call.Grant != a.grants[call.Caller] {
			delete(a.pending, ticket)
			call.answer <- encode(map[string]string{"error": "revoked"})
		}
	}
	a.expires = time.Now().Add(35 * time.Second)
	queue := a.queue
	a.mu.Unlock()
	if q.Register {
		return map[string]bool{"registered": true}, nil
	}
	if len(q.Grants) == 0 {
		return struct{}{}, nil
	}
	wait, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	for {
		select {
		case <-wait.Done():
			return struct{}{}, nil
		case call := <-queue:
			a.mu.Lock()
			valid := a.pending[call.Ticket] == call && a.grants[call.Caller] == call.Grant
			a.mu.Unlock()
			if valid {
				return call, nil
			}
		}
	}
}

func (a *agentController) identify(key string) (string, string) {
	if len(key) != 69 || !strings.HasPrefix(key, "agm1_") {
		return "", ""
	}
	sum := sha256.Sum256([]byte(key))
	hash := hex.EncodeToString(sum[:])
	a.mu.Lock()
	defer a.mu.Unlock()
	if time.Now().Before(a.expires) {
		for name, grant := range a.grants {
			if subtle.ConstantTimeCompare([]byte(grant), []byte(hash)) == 1 {
				return name, grant
			}
		}
	}
	return "", ""
}

func (a *agentController) invoke(ctx context.Context, caller, grant, tool string, args jsontext.Value) jsontext.Value {
	call := &managerCall{rand.Text(), caller, grant, tool, args, make(chan jsontext.Value, 1)}
	a.mu.Lock()
	if a.grants[caller] != grant || len(a.pending) >= 8 || !time.Now().Before(a.expires) {
		a.mu.Unlock()
		return mcpResult("Manager unavailable or busy.", true)
	}
	a.pending[call.Ticket] = call
	queue := a.queue
	a.mu.Unlock()
	defer func() {
		a.mu.Lock()
		delete(a.pending, call.Ticket)
		a.mu.Unlock()
	}()
	timeout, cancel := context.WithTimeout(ctx, 12*time.Second)
	defer cancel()
	select {
	case queue <- call:
	case <-timeout.Done():
		return mcpResult("Manager busy.", true)
	}
	select {
	case result := <-call.answer:
		var report struct {
			Error string `json:"error"`
		}
		if json.Unmarshal(result, &report) == nil {
			return mcpResult(string(result), report.Error != "")
		}
	case <-timeout.Done():
	}
	return mcpResult("Phone did not confirm receipt. Inspect pending work before retrying.", true)
}

func managerTools() []any {
	type props = map[string]any
	str := func(d string) props { return props{"type": "string", "description": d} }
	tool := func(name, description string, fields props, required ...string) props {
		schema := props{"type": "object", "properties": fields, "additionalProperties": false}
		if len(required) != 0 {
			schema["required"] = required
		}
		return props{"name": name, "description": description, "inputSchema": schema}
	}
	return []any{
		tool("agent_manager_guide", "Read the bundled setup and repair skill first. Includes Termux and Ubuntu PRoot routing and verification.", props{}),
		tool("agent_manager_inspect", "Discover this phone's supported ACP routes and matching saved agents. No programs run.", props{
			"query": str("Agent ID, name, or part of a name."),
		}),
		tool("agent_manager_request", "Propose ONE reviewed operation. Only a human can approve it in AntiGem. Read agent_manager_guide before use.", props{
			"action": props{"type": "string", "enum": []string{"install", "connect", "test", "show", "hide", "repair"}},
			"environment": props{"type": "string", "enum": []string{"termux", "ubuntu"}},
			"agent": str("Bundled ID from inspect, for install."),
			"profile": str("Saved profile ID from inspect, for test, show, hide or repair."),
			"name": str("Display name for an existing command."),
			"program": str("Existing executable name or absolute path, never a shell command."),
			"args": props{"type": "array", "items": props{"type": "string"}, "maxItems": 24},
		}, "action"),
		tool("agent_manager_status", "Check only your own proposal. Do not repeat an install after a timeout.", props{
			"ticket": str("Proposal ticket. Omit for your most recent proposal."),
		}),
	}
}

// ServeAgentManager is deliberately outside CORS, request tracing and the
// operator middleware. Every request needs the separate scoped bearer grant.
func (s *Local) ServeAgentManager(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	s.mu.Lock()
	address := s.cfg.MCPAddress
	active := !s.closed && s.cfg.Full
	s.mu.Unlock()
	u, parseErr := url.Parse(address)
	auth := r.Header.Values("Authorization")
	if !active || err != nil || !net.ParseIP(host).IsLoopback() || parseErr != nil || address == "" || u.Host != r.Host ||
		r.URL.Path != AgentManagerPath || r.URL.RawPath != "" || r.URL.RawQuery != "" || r.URL.ForceQuery ||
		len(r.Header.Values("Origin")) != 0 || len(r.Header.Values("X-Forwarded-For")) != 0 || len(r.Header.Values("Forwarded")) != 0 ||
		len(auth) != 1 || !strings.HasPrefix(auth[0], "Bearer ") {
		w.WriteHeader(http.StatusForbidden)
		return
	}
	caller, grant := s.assistant.identify(strings.TrimPrefix(auth[0], "Bearer "))
	if caller == "" {
		w.WriteHeader(http.StatusUnauthorized)
		return
	}
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", "POST")
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	b, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 32<<10))
	var f frame
	if err != nil || !validJSON(b) || json.Unmarshal(b, &f) != nil || f.RPC != "2.0" || f.Method == "" || f.Error != nil || f.Result != nil {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	if f.ID == nil && strings.HasPrefix(f.Method, "notifications/") {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	if len(f.ID) > 256 || f.ID.Kind() != '"' && f.ID.Kind() != '0' {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	reply := frame{RPC: "2.0", ID: f.ID}
	bad := func() { reply.Error = encode(map[string]any{"code": -32602, "message": "Invalid parameters"}) }
	switch f.Method {
	case "initialize":
		var init struct {
			Version string `json:"protocolVersion"`
		}
		if json.Unmarshal(f.Params, &init) != nil {
			bad()
			break
		}
		switch init.Version {
		case "2025-03-26", "2025-06-18", mcpVersion:
		default:
			init.Version = mcpVersion
		}
		reply.Result = encode(map[string]any{"protocolVersion": init.Version, "instructions": managerInstructions,
			"serverInfo": map[string]string{"name": "antigem-agent-manager", "version": "1"},
			"capabilities": map[string]any{"tools": struct{}{}, "resources": struct{}{}}})
	case "ping":
		reply.Result = encode(struct{}{})
	case "resources/list":
		reply.Result = encode(map[string]any{"resources": []any{map[string]string{"uri": skillURI, "name": "AntiGem agent setup", "mimeType": "text/markdown"}}})
	case "resources/templates/list":
		reply.Result = encode(map[string]any{"resourceTemplates": []any{}})
	case "resources/read":
		var q struct {
			URI string `json:"uri"`
		}
		if json.Unmarshal(f.Params, &q) != nil || q.URI != skillURI {
			bad()
			break
		}
		reply.Result = encode(map[string]any{"contents": []any{map[string]string{"uri": skillURI, "mimeType": "text/markdown", "text": agentManagerSkill}}})
	case "tools/list":
		reply.Result = encode(map[string]any{"tools": managerTools()})
	case "tools/call":
		var q struct {
			Name string `json:"name"`
			Args jsontext.Value `json:"arguments"`
		}
		if json.Unmarshal(f.Params, &q) != nil || q.Args != nil && q.Args.Kind() != '{' {
			bad()
			break
		}
		if q.Args == nil {
			q.Args = encode(struct{}{})
		}
		switch q.Name {
		case "agent_manager_guide":
			reply.Result = mcpResult(agentManagerSkill, false)
		case "agent_manager_inspect", "agent_manager_request", "agent_manager_status":
			reply.Result = s.assistant.invoke(r.Context(), caller, grant, q.Name, q.Args)
		default:
			bad()
		}
	default:
		reply.Error = encode(map[string]any{"code": -32601, "message": "Method not found"})
	}
	w.Header().Set("Content-Type", "application/json")
	w.Write(encode(reply))
}
