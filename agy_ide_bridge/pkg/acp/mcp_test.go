package acp

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"gemini-server/pkg/config"
)

type mcpObj = map[string]any

func dummyMCP(request frame, tools ...string) frame {
	out := frame{RPC: "2.0", ID: request.ID}
	switch request.Method {
	case "initialize":
		out.Result = encode(mcpObj{"protocolVersion": mcpVersion, "capabilities": mcpObj{"tools": mcpObj{}}, "serverInfo": mcpObj{"name": "Test", "version": "1"}})
	case "tools/list":
		var items []any
		for _, tool := range tools {
			items = append(items, mcpObj{"name": tool, "inputSchema": mcpObj{"type": "object"}})
		}
		out.Result = encode(mcpObj{"tools": items})
	case "tools/call":
		out.Result = mcpResult("sample", false)
	case "notifications/initialized":
	default:
		return rpcError(request.ID, -32601)
	}
	return out
}
func runMCPServer() int {
	in := bufio.NewReader(os.Stdin)
	for {
		line, e := readFrame(in, mcpMaxMessage)
		if e != nil {
			return 0
		}
		var msg frame
		if json.Unmarshal(line, &msg) != nil {
			return 1
		}
		reply := dummyMCP(msg, "echo")
		if msg.ID != nil {
			fmt.Println(string(encode(reply)))
		}
	}
}
func mcpPost(ctx context.Context, address, token string, request frame) (frame, int) {
	request.RPC = "2.0"
	req, e := http.NewRequestWithContext(ctx, "POST", address, bytes.NewReader(encode(request)))
	if e != nil {
		return frame{}, 0
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json, text/event-stream")
	client := mcpClient()
	defer client.CloseIdleConnections()
	res, e := client.Do(req)
	if e != nil {
		return frame{}, 0
	}
	defer res.Body.Close()
	data, _ := io.ReadAll(res.Body)
	var reply frame
	_ = json.Unmarshal(data, &reply)
	return reply, res.StatusCode
}
func mcpTestMessage(id int, method string, params any) frame {
	msg := frame{RPC: "2.0", Method: method, Params: encode(params)}
	if id > 0 {
		msg.ID = encode(id)
	}
	return msg
}
func mcpHello() frame {
	return mcpTestMessage(1, "initialize", mcpObj{"protocolVersion": mcpVersion, "clientInfo": mcpObj{"name": "test", "version": "1"}, "capabilities": mcpObj{}})
}
func mcpReady() frame { return mcpTestMessage(0, "notifications/initialized", mcpObj{}) }

type mcpTestWire struct {
	Name    string             `json:"name"`
	Type    string             `json:"type"`
	URL     string             `json:"url"`
	Headers []terminalVariable `json:"headers"`
	Command string             `json:"command"`
	Args    []string           `json:"args"`
	Env     []terminalVariable `json:"env"`
}

func testMCPConnection(service mcpTestWire, cwd string) bool {
	var send func(frame) (frame, int)
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	if service.Type == "http" {
		if len(service.Headers) != 1 {
			return false
		}
		key := strings.TrimPrefix(service.Headers[0].Value, "Bearer ")
		send = func(msg frame) (frame, int) { return mcpPost(ctx, service.URL, key, msg) }
	} else if service.Type == "stdio" || service.Type == "" {
		if !filepath.IsAbs(service.Command) || len(service.Args) != 1 || service.Args[0] != "--acp-mcp" {
			return false
		}
		cmd := exec.CommandContext(ctx, service.Command, service.Args...)
		cmd.Env = []string{}
		for _, p := range service.Env {
			cmd.Env = append(cmd.Env, p.Name+"="+p.Value)
		}
		w, e := cmd.StdinPipe()
		if e != nil {
			return false
		}
		r, e := cmd.StdoutPipe()
		if e != nil {
			return false
		}
		if cmd.Start() != nil {
			return false
		}
		defer func() { w.Close(); _ = cmd.Wait() }()
		in := bufio.NewReader(r)
		send = func(msg frame) (frame, int) {
			if _, e := w.Write(append(encode(msg), '\n')); e != nil {
				return frame{}, 0
			}
			if msg.ID == nil {
				return frame{}, 202
			}
			reply, e := readFrame(in, mcpMaxMessage)
			var f frame
			if e != nil || json.Unmarshal(reply, &f) != nil {
				return frame{}, 0
			}
			return f, 200
		}
	} else {
		return false
	}
	if reply, status := send(mcpHello()); status != 200 || reply.Result == nil {
		return false
	}
	if _, status := send(mcpReady()); status != 202 {
		return false
	}
	list, status := send(mcpTestMessage(2, "tools/list", mcpObj{}))
	var results struct {
		Tools []struct {
			Name string `json:"name"`
		} `json:"tools"`
	}
	if status != 200 || json.Unmarshal(list.Result, &results) != nil || len(results.Tools) != 1 {
		return false
	}
	tool := results.Tools[0].Name
	args := mcpObj{}
	switch tool {
	case "read_text_file":
		args["path"] = filepath.Join(cwd, "selected.txt")
	case "write_text_file":
		args["path"] = filepath.Join(cwd, "selected.txt")
		args["content"] = "changed\n"
	case "run_command":
		prog, _ := os.Executable()
		args["command"] = prog
		args["args"] = []string{"--acp-terminal-child", "stream", "one argument"}
		args["env"] = []terminalVariable{{"TEST_ACP_NAME", "literal value"}}
		args["outputByteLimit"] = 9
	}
	result, status := send(mcpTestMessage(3, "tools/call", mcpObj{"name": tool, "arguments": args}))
	if status != 200 || result.Error != nil || !bytes.Contains(result.Result, []byte(`"isError":false`)) {
		return false
	}
	if tool == "read_text_file" && !bytes.Contains(result.Result, []byte("selected text")) {
		return false
	}
	return true
}

func runMCPPeer() int {
	in := bufio.NewReader(os.Stdin)
	var servers []mcpTestWire
	var cwd string
	var version int
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	update := func(o mcpObj) {
		send(frame{Method: "session/update", Params: encode(mcpObj{"sessionId": "sample", "update": o})})
	}
	for {
		line, e := readFrame(in, mcpMaxMessage)
		if e != nil {
			return 0
		}
		var msg frame
		if json.Unmarshal(line, &msg) != nil {
			return 1
		}
		var p struct {
			Version int              `json:"protocolVersion"`
			Servers []mcpTestWire    `json:"mcpServers"`
			Cwd     string           `json:"cwd"`
			Prompt  []jsontext.Value `json:"prompt"`
		}
		if json.Unmarshal(msg.Params, &p) != nil {
			return 2
		}
		respond := func(o mcpObj) { send(frame{ID: msg.ID, Result: encode(o)}) }
		switch msg.Method {
		case "initialize":
			version = p.Version
			if version == 1 {
				respond(mcpObj{"protocolVersion": 1, "agentCapabilities": mcpObj{"mcpCapabilities": mcpObj{"http": true, "sse": true}, "sessionCapabilities": mcpObj{"resume": mcpObj{}}}})
			} else {
				respond(mcpObj{"protocolVersion": 2, "info": mcpObj{"name": "MCP peer", "version": "1"}, "capabilities": mcpObj{"session": mcpObj{"mcp": mcpObj{"http": mcpObj{}, "stdio": mcpObj{}}}}})
			}
		case "session/new", "session/resume":
			servers = p.Servers
			cwd = p.Cwd
			if !bytes.Contains(msg.Params, []byte(`"mcpServers":`)) {
				return 3
			}
			for _, s := range servers {
				if version == 2 && (s.Type == "" || s.Type == "sse") || version == 1 && s.Type == "stdio" {
					return 4
				}
			}
			respond(mcpObj{"sessionId": "sample"})
		case "session/prompt":
			if version == 2 {
				respond(mcpObj{"messageId": "question"})
				update(mcpObj{"sessionUpdate": "state_update", "state": "running"})
				update(mcpObj{"sessionUpdate": "user_message", "messageId": "question", "content": p.Prompt})
			}
			for _, s := range servers {
				if !testMCPConnection(s, cwd) {
					return 8
				}
			}
			update(mcpObj{"sessionUpdate": "agent_message_chunk", "messageId": "reply", "content": mcpObj{"type": "text", "text": fmt.Sprintf("%d services", len(servers))}})
			if version == 1 {
				respond(mcpObj{"stopReason": "end_turn"})
			} else {
				update(mcpObj{"sessionUpdate": "state_update", "state": "idle", "stopReason": "end_turn"})
			}
		}
	}
}

type mcpTestHost struct {
	*hostLab
	v      Viewer
	run    *run
	server *httptest.Server
}

func setupMCP(t *testing.T, pref Preference) *mcpTestHost { return setupMCPOwner(t, pref, "chat") }
func setupMCPOwner(t *testing.T, pref Preference, purpose string) *mcpTestHost {
	t.Helper()
	l := host(t)
	local := Local{manager: l.m, cfg: l.m.cfg}
	server := httptest.NewServer(http.HandlerFunc(local.ServeMCP))
	t.Cleanup(server.Close)
	l.m.cfg.MCPAddress = server.URL + mcpPath
	l.m.cfg.MCPHome = t.TempDir()
	local.cfg = l.m.cfg
	l.spec.Args = []string{"--acp-mcp-peer"}
	l.spec.Features = ClientFeatures{Terminal: true, FilesRead: true, FilesWrite: true}
	l.spec.Preference = pref
	l.a.Purpose = purpose
	l.spec.Settings = &ProfileReport{Fingerprint: "selection", Policies: map[string]bool{"mcp": true, "filesRead": true, "filesWrite": true, "terminal": true}}
	l.a.Fingerprint = "selection"
	v := l.start()
	r, e := l.m.accountOwner(v, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	if _, pending, e := l.m.initialAccount(t.Context(), v, l.a); pending || e != nil {
		t.Fatal("bind", e)
	}
	return &mcpTestHost{l, v, r, server}
}
func (l *mcpTestHost) operation(op string, req MCPRequest) (any, error) {
	return l.m.mcpOperation(l.Context(), op, localRequest{Viewer: l.v, MCP: req, Trust: true}, l.a.Actor)
}
func (l *mcpTestHost) selectNames(custom map[string]jsontext.Value, names ...string) MCPRequest {
	l.Helper()
	req := MCPRequest{Minutes: 5, Custom: custom}
	menu, e := l.operation("mcp_list", req)
	if e != nil {
		l.Fatal(e)
	}
	for _, name := range names {
		i := slices.IndexFunc(menu.(MCPMenu).Servers, func(item MCPCandidate) bool { return item.Name == name })
		if i < 0 {
			l.Fatal("not in catalog", name)
		}
		req.Choices = append(req.Choices, MCPChoice{Name: name, Version: menu.(MCPMenu).Servers[i].Version})
	}
	return req
}
func (l *mcpTestHost) review(req MCPRequest) MCPMenu {
	l.Helper()
	menu, e := l.operation("mcp_review", req)
	if e != nil {
		l.Fatal(e)
	}
	return menu.(MCPMenu)
}
func (l *mcpTestHost) approve(req MCPRequest) MCPMenu {
	l.Helper()
	menu := l.review(req)
	if menu.Review == "" {
		l.Fatal("review issue", menu.Issue, menu.Servers[0].Issue)
	}
	if _, e := l.operation("mcp_apply", MCPRequest{Review: menu.Review}); e != nil {
		l.Fatal("apply", e)
	}
	if _, e := l.operation("mcp_apply", MCPRequest{Review: menu.Review}); e == nil {
		l.Fatal("approval reusable")
	}
	return menu
}
func (l *mcpTestHost) post(g *mcpGrant, f frame, status int) frame {
	l.Helper()
	reply, code := mcpPost(l.Context(), l.m.cfg.MCPAddress, g.key, f)
	if code != status {
		l.Fatal("status", f.Method, code, "expected", status)
	}
	return reply
}

func testServer(t *testing.T, seen *atomic.Int32, tools ...string) *httptest.Server {
	t.Helper()
	up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seen.Add(1)
		body, _ := io.ReadAll(r.Body)
		var req frame
		if json.Unmarshal(body, &req) != nil {
			w.WriteHeader(400)
			return
		}
		if req.Method == "initialize" {
			w.Header().Set("MCP-Session-Id", "synthetic")
		} else if r.Header.Get("MCP-Session-Id") != "synthetic" {
			w.WriteHeader(400)
			return
		}
		if req.ID == nil {
			w.WriteHeader(202)
			return
		}
		if req.Method == "tools/call" {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprintf(w, "event: message\ndata: %s\n\n", encode(dummyMCP(req, tools...)))
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.Write(encode(dummyMCP(req, tools...)))
	}))
	t.Cleanup(up.Close)
	return up
}

func TestMCPExplicitSelectionRotationAndFiltering(t *testing.T) {
	l := setupMCP(t, PreviewOnly)
	var first, other atomic.Int32
	allow := testServer(t, &first, "echo", "admin", "spawn_agent")
	deny := testServer(t, &other, "unused")
	save := func(rotate bool) {
		_, e := config.SaveMCP(l.m.cfg.MCPHome, encode(mcpObj{"mcpServers": mcpObj{
			"chosen":   mcpObj{"serverUrl": allow.URL, "headers": mcpObj{"Authorization": "saved-private"}, "disabledTools": []string{"admin"}, "disabled": rotate},
			"declined": mcpObj{"serverUrl": deny.URL},
		}}))
		if e != nil {
			t.Fatal(e)
		}
	}
	save(false)
	req := l.selectNames(nil, "chosen", "antigem-status")
	if _, e := l.m.createSession(t.Context(), l.v, l.a); !errors.Is(e, ErrMCP) {
		t.Fatal("implicit launch", e)
	}
	if l.review(req).Servers[0].Issue != "credential" {
		t.Fatal("inherited credential")
	}
	req.Choices[0].Credentials = map[string]string{"Authorization": "dedicated-value"}
	menu := l.approve(req)
	if bytes.Contains(encode(menu), []byte("saved-private")) || bytes.Contains(encode(menu), []byte("dedicated-value")) {
		t.Fatal("exposed credential")
	}
	g := l.run.mcp.grants[0]
	if g.snapshot().Calls != 0 || !g.snapshot().Declared || g.snapshot().Initialized || first.Load() != 0 || other.Load() != 0 {
		t.Fatal("declaration counted as use")
	}
	if l.post(g, mcpHello(), 200).Error != nil {
		t.Fatal("initialize")
	}
	l.post(g, mcpReady(), 202)
	list := l.post(g, mcpTestMessage(2, "tools/list", mcpObj{}), 200)
	if !bytes.Contains(list.Result, []byte("echo")) || bytes.Contains(list.Result, []byte("admin")) || bytes.Contains(list.Result, []byte("spawn_agent")) || g.snapshot().Issue != "partial" {
		t.Fatal("tool exposure")
	}
	for id, name := range []string{"admin", "spawn_agent", "missing"} {
		if l.post(g, mcpTestMessage(3+id, "tools/call", mcpObj{"name": name}), 200).Error == nil {
			t.Fatal("not filtered", name)
		}
	}
	call := mcpTestMessage(6, "tools/call", mcpObj{"name": "echo"})
	if !bytes.Contains(l.post(g, call, 200).Result, []byte("sample")) || g.snapshot().Calls != 1 {
		t.Fatal("successful call")
	}
	l.post(g, call, 409)
	save(true)
	l.post(g, mcpTestMessage(7, "tools/call", mcpObj{"name": "echo"}), 403)
	if !g.snapshot().Revoked || g.snapshot().Issue != "changed" || other.Load() != 0 {
		t.Fatal("rotation or refused server")
	}
	if l.run.mcp.grants[1].snapshot().Revoked {
		t.Fatal("unrelated grant lost")
	}
	if _, e := l.operation("mcp_revoke", MCPRequest{Name: "antigem-status"}); e != nil {
		t.Fatal(e)
	}
	l.post(l.run.mcp.grants[1], mcpHello(), 403)
	if _, e := l.m.mcpOperation(t.Context(), "mcp_status", localRequest{Viewer: l.v}, "other"); e == nil {
		t.Fatal("foreign owner")
	}
}

func TestMCPRejectionCases(t *testing.T) {
	l := setupMCP(t, PreviewOnly)
	listener, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	unavailable := "http://" + listener.Addr().String()
	listener.Close()
	servers := map[string]jsontext.Value{
		"missing":   encode(mcpObj{"url": unavailable}),
		"legacy":    encode(mcpObj{"type": "sse", "url": unavailable}),
		"recursive": encode(mcpObj{"url": l.server.URL + "/jarvis"}),
		"self":      encode(mcpObj{"url": l.server.URL}),
		"binary":    encode(mcpObj{"command": "/missing/acp-executable"}),
		"off":       encode(mcpObj{"disabled": true, "command": "/missing"}),
		"untrusted": encode(mcpObj{"url": "http://example.invalid/"}),
	}
	for key, issue := range map[string]string{"missing": "unreachable", "legacy": "transport", "recursive": "recursive", "self": "recursive", "binary": "launch", "off": "disabled", "untrusted": "invalid"} {
		menu := l.review(l.selectNames(servers, key))
		if menu.Review != "" || menu.Servers[0].Issue != issue {
			t.Fatal(key, menu.Servers[0].Issue)
		}
	}
	duplicate := l.review(l.selectNames(servers, "antigem-read", "antigem-read"))
	if duplicate.Review != "" || duplicate.Servers[1].Issue != "duplicate" {
		t.Fatal("duplicate")
	}
	l.approve(l.selectNames(nil))
	if len(l.run.mcp.grants) != 0 {
		t.Fatal("inherited services")
	}
}

func TestMCPNewHostAndMissingTools(t *testing.T) {
	l := setupMCP(t, Stable)
	other := setupMCP(t, Stable)
	var count atomic.Int32
	dummy := testServer(t, &count)
	keys := map[string]jsontext.Value{"empty": encode(mcpObj{"url": dummy.URL})}
	req := l.selectNames(keys, "empty")
	if got := other.review(req); got.Review != "" || got.Servers[0].Issue != "changed" {
		t.Fatal("host inheritance")
	}
	l.approve(req)
	g := l.run.mcp.grants[0]
	l.post(g, mcpHello(), 200)
	l.post(g, mcpReady(), 202)
	if g.snapshot().Issue != "missing_tools" {
		t.Fatal("unusable tools")
	}
	other.post(g, mcpHello(), 403)
	reqHTTP, _ := http.NewRequest("POST", l.m.cfg.MCPAddress, bytes.NewReader(encode(mcpHello())))
	reqHTTP.Header.Set("Origin", "https://invalid.example")
	reqHTTP.Header.Set("Authorization", "Bearer "+g.key)
	reply, e := http.DefaultClient.Do(reqHTTP)
	if e != nil {
		t.Fatal(e)
	}
	reply.Body.Close()
	if reply.StatusCode != 403 {
		t.Fatal("browser origin")
	}
	l.run.process.conn.mu.Lock()
	_ = l.run.process.conn.accountChange(AuthStatus{State: "changed"}, true)
	l.run.process.conn.mu.Unlock()
	l.post(g, mcpHello(), 403)
	if !g.snapshot().Revoked {
		t.Fatal("account change left an active grant")
	}
}

func TestMCPV2ServicesReuseReviewedEffects(t *testing.T) {
	for _, name := range []string{"read", "write", "command"} {
		t.Run(name, func(t *testing.T) {
			l := setupMCP(t, PreviewOnly)
			path := filepath.Join(l.a.Workspace, "selected.txt")
			if os.WriteFile(path, []byte("selected text"), 0600) != nil {
				t.Fatal("file")
			}
			l.approve(l.selectNames(nil, "antigem-"+name))
			g := l.run.mcp.grants[0]
			test := mcpTestWire{URL: l.m.cfg.MCPAddress, Type: "http", Headers: []terminalVariable{{"Authorization", "Bearer " + g.key}}}
			result := make(chan bool, 1)
			go func() { result <- testMCPConnection(test, l.a.Workspace) }()
			d := l.waitDecision()
			q := localRequest{Trust: true, Ticket: d.Ticket, Answer: DecisionReply{Proof: d.Proof}, Viewer: l.v}
			if name == "command" {
				p, e := l.m.terminalOperation(t.Context(), "terminal_review", q, l.a.Actor)
				if e != nil {
					t.Fatal("command preview", e)
				}
				q.Job = TerminalAction{Account: true, Network: true, Review: p.(TerminalReview).ID}
				if _, e = l.m.terminalOperation(t.Context(), "terminal_start", q, l.a.Actor); e != nil {
					t.Fatal(e)
				}
			} else {
				q.File.Editor.Source = "disk"
				p, e := l.m.fileOperation("file_preview", q, l.a.Actor)
				if e != nil {
					t.Fatal("file preview", e)
				}
				q.File.Review = p.(FileView).Review
				if _, e = l.m.fileOperation("file_apply", q, l.a.Actor); e != nil {
					t.Fatal("file apply", e)
				}
			}
			select {
			case completed := <-result:
				if !completed || g.snapshot().Calls != 1 {
					t.Fatal("missing MCP result", g.snapshot())
				}
			case <-time.After(7 * time.Second):
				t.Fatal("MCP tool stalled")
			}
			data, e := os.ReadFile(path)
			if e != nil || (string(data) == "changed\n") != (name == "write") {
				t.Fatal("incorrect change")
			}
			if l.run.process.conn.Snapshot().Metrics.Callbacks != 0 {
				t.Fatal("callback outstanding")
			}
		})
	}
}
func (l *mcpTestHost) waitDecision() Decision {
	l.Helper()
	end := time.Now().Add(5 * time.Second)
	for time.Now().Before(end) {
		list, err := l.m.decisions(l.v, l.a.Actor)
		if err != nil {
			l.Fatal(err)
		}
		if len(list.Pending) == 1 {
			return list.Pending[0]
		}
		time.Sleep(10 * time.Millisecond)
	}
	l.Fatal("no MCP approval")
	return Decision{}
}
func TestMCPWithdrawalCancelsPendingReview(t *testing.T) {
	l := setupMCP(t, PreviewOnly)
	l.approve(l.selectNames(nil, "antigem-write"))
	g := l.run.mcp.grants[0]
	v := mcpTestWire{URL: l.m.cfg.MCPAddress, Type: "http", Headers: []terminalVariable{{"Authorization", "Bearer " + g.key}}}
	done := make(chan bool, 1)
	go func() { done <- testMCPConnection(v, l.a.Workspace) }()
	d := l.waitDecision()
	q := localRequest{Trust: true, Ticket: d.Ticket, Answer: DecisionReply{Proof: d.Proof}, Viewer: l.v, File: FileAction{Editor: EditorRevision{Source: "disk"}}}
	view, e := l.m.fileOperation("file_preview", q, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	q.File.Review = view.(FileView).Review
	if _, e = l.operation("mcp_revoke", MCPRequest{Name: "antigem-write"}); e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.fileOperation("file_apply", q, l.a.Actor); e == nil {
		t.Fatal("write outlived grant")
	}
	select {
	case ok := <-done:
		if ok {
			t.Fatal("successful write after revoke")
		}
	case <-time.After(3 * time.Second):
		t.Fatal("call held after withdrawal")
	}
	if _, e = os.Stat(filepath.Join(l.a.Workspace, "selected.txt")); !os.IsNotExist(e) {
		t.Fatal("changed file")
	}
}

func TestMCPStdioAndLegacySSE(t *testing.T) {
	l := setupMCP(t, Stable)
	var post chan []byte = make(chan []byte, 8)
	sse := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == "GET" {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprint(w, "event: endpoint\ndata: /messages?session=test\n\n")
			w.(http.Flusher).Flush()
			for {
				select {
				case <-r.Context().Done():
					return
				case data := <-post:
					fmt.Fprintf(w, "event: message\ndata: %s\n\n", data)
					w.(http.Flusher).Flush()
				}
			}
		}
		if r.URL.Path != "/messages" || r.URL.RawQuery != "session=test" {
			w.WriteHeader(403)
			return
		}
		data, _ := io.ReadAll(r.Body)
		var f frame
		if json.Unmarshal(data, &f) != nil {
			w.WriteHeader(400)
			return
		}
		if f.ID != nil {
			post <- encode(dummyMCP(f, "echo"))
		}
		w.WriteHeader(202)
	}))
	defer func() { l.run.cancel(); sse.Close() }()
	source := filepath.Join(l.a.Workspace, "helper")
	content, e := os.ReadFile(l.spec.Program)
	if e != nil || os.WriteFile(source, content, 0700) != nil {
		t.Fatal("copy test executable")
	}
	custom := map[string]jsontext.Value{
		"cli":    encode(mcpObj{"command": source, "args": []string{"--acp-mcp-stdio"}}),
		"events": encode(mcpObj{"type": "sse", "url": sse.URL}),
	}
	plan := l.approve(l.selectNames(custom, "cli", "events"))
	var wire mcpTestWire
	if json.Unmarshal(plan.Servers[0].Transfer, &wire) != nil || wire.Type != "" || len(wire.Args) != 1 || len(wire.Env) != 2 {
		t.Fatal("v1 stdio")
	}
	wire.Env[1].Value = l.run.mcp.grants[0].key
	if !testMCPConnection(wire, l.a.Workspace) {
		t.Fatal("stdio relay")
	}
	grant := l.run.mcp.grants[1]
	req, _ := http.NewRequestWithContext(t.Context(), "GET", l.m.cfg.MCPAddress+"/sse", nil)
	req.Header.Set("Authorization", "Bearer "+grant.key)
	stream, e := http.DefaultClient.Do(req)
	if e != nil || stream.StatusCode != 200 {
		t.Fatal("legacy endpoint", e)
	}
	defer stream.Body.Close()
	reader := sseReader{bufio.NewReader(stream.Body)}
	event, ep, e := reader.next()
	if e != nil || event != "endpoint" {
		t.Fatal(e)
	}
	for _, f := range []frame{mcpHello(), mcpReady(), mcpTestMessage(2, "tools/list", mcpObj{}), mcpTestMessage(3, "tools/call", mcpObj{"name": "echo"})} {
		_, code := mcpPost(t.Context(), l.server.URL+string(ep), grant.key, f)
		if code != 202 {
			t.Fatal("post event", code)
		}
		if f.ID == nil {
			continue
		}
		data, e := reader.message()
		var response frame
		if e != nil || json.Unmarshal(data, &response) != nil || response.Error != nil || !bytes.Equal(f.ID, response.ID) {
			t.Fatal("legacy reply", e, string(data))
		}
	}
	if grant.snapshot().Calls != 1 {
		t.Fatal("unobserved SSE call")
	}
}

func TestMCPResumeRequiresFreshDeclarations(t *testing.T) {
	for _, version := range []Preference{Stable, PreviewOnly} {
		l := setupMCPOwner(t, version, "history")
		restore := func() error {
			_, e := l.m.manageSession(t.Context(), "session_restore", l.v, l.a.Actor, "resume", SessionRequest{ID: "sample", Saved: true})
			return e
		}
		if !errors.Is(restore(), ErrMCP) {
			t.Fatal("resumed without selection")
		}
		l.approve(l.selectNames(nil, "antigem-status"))
		if l.run.mcp.grants[0].snapshot().Declared {
			t.Fatal("declared before resume")
		}
		if e := restore(); e != nil {
			t.Fatal("resume", version, e)
		}
		if !l.run.mcp.grants[0].snapshot().Declared {
			t.Fatal("missing grant after resume")
		}
		if e := l.m.submit(l.v, l.a.Actor, "execute", "run"); e != nil {
			t.Fatal(e)
		}
		until := time.Now().Add(3 * time.Second)
		for l.run.mcp.grants[0].snapshot().Calls != 1 {
			if time.Now().After(until) {
				t.Fatal("lost selected server on resume")
			}
			time.Sleep(5 * time.Millisecond)
		}
	}
}
func TestMCPApprovalInvalidatedOnCatalogEdit(t *testing.T) {
	l := setupMCP(t, PreviewOnly)
	var count atomic.Int32
	dummy := testServer(t, &count, "echo")
	save := func(rotate bool) {
		value := "first"
		if rotate {
			value = "next"
		}
		_, e := config.SaveMCP(l.m.cfg.MCPHome, encode(mcpObj{"mcpServers": mcpObj{"a": mcpObj{"url": dummy.URL, "headers": mcpObj{"X-Sample": value}}}}))
		if e != nil {
			t.Fatal(e)
		}
	}
	save(false)
	p := l.review(l.selectNames(nil, "a"))
	save(true)
	if _, e := l.operation("mcp_apply", MCPRequest{Review: p.Review}); !errors.Is(e, ErrMCP) {
		t.Fatal("edited server applied", e)
	}
	if count.Load() != 0 {
		t.Fatal("unreviewed connection")
	}
}
