package acp

import (
	"bytes"
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"gemini-server/pkg/security"
)

func TestMain(m *testing.M) {
	if len(os.Args) == 1 && filepath.Base(os.Args[0]) == "test-operator-bridge" {
		os.Exit(runWorkPeer())
	}
	if len(os.Args) == 2 {
		switch os.Args[1] {
		case "--acp-work-peer":
			os.Exit(runWorkPeer())
		case "--acp-mcp-peer":
			os.Exit(runMCPPeer())
		case "--acp-mcp-stdio":
			os.Exit(runMCPServer())
		case "--acp-mcp":
			os.Exit(MCPStdio(os.Stdin, os.Stdout))
		}
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-terminal-peer" {
		os.Exit(runTerminalPeer())
	}
	if len(os.Args) > 2 && os.Args[1] == "--acp-terminal-child" {
		os.Exit(runTerminalChild(os.Args[2]))
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-file-peer" {
		os.Exit(runFilePeer())
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-decision-peer" {
		os.Exit(runDecisionPeer())
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-media-peer" {
		os.Exit(runMediaPeer())
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-options-peer" {
		os.Exit(runOptionsPeer())
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-history-peer" {
		os.Exit(runHistoryPeer())
	}
	if len(os.Args) > 1 && os.Args[1] == "--acp-auth-peer" {
		os.Exit(runAccountPeer())
	}
	if len(os.Args) == 2 && os.Args[1] == "--acp-fixture" {
		if os.Getenv("ACP_DO_NOT_INHERIT") != "" {
			os.Exit(3)
		}
		os.Exit(Fixture(os.Stdin, os.Stdout))
	}
	os.Exit(m.Run())
}

type hostLab struct {
	*testing.T
	m      *Manager
	a      Authority
	revoke context.CancelFunc
	spec   Launch
	clock  atomic.Int64
}

func host(t *testing.T) *hostLab {
	t.Helper()
	t.Setenv("ACP_DO_NOT_INHERIT", "synthetic")
	root, e := filepath.EvalSymlinks(t.TempDir())
	if e != nil {
		t.Fatal(e)
	}
	project := filepath.Join(root, "project")
	if e = os.Mkdir(project, 0700); e != nil {
		t.Fatal(e)
	}
	c, cancel := context.WithCancel(t.Context())
	t.Cleanup(cancel)
	l := &hostLab{T: t, revoke: cancel, a: Authority{Actor: "local", Profile: "test", Account: "one", Revision: 1, Workspace: project, Context: c, Launch: true, Write: true, Decide: true}}
	opt := LocalOptions(filepath.Join(root, "state"), "1")
	opt.Grace = 50 * time.Millisecond
	opt.Limits.Call = 5 * time.Second
	opt.Now = func() time.Time { return time.UnixMilli(l.clock.Load()) }
	l.m, e = NewManager(opt)
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(func() { l.m.Close() })
	prog, e := os.Executable()
	if e != nil {
		t.Fatal(e)
	}
	prog, e = filepath.EvalSymlinks(prog)
	if e != nil {
		t.Fatal(e)
	}
	l.spec = Launch{Program: prog, Workspace: project, Profile: "test", Revision: 1, Account: "one", Args: []string{"--acp-fixture"}, Env: map[string]string{"FIXTURE": "synthetic-only"}, Preference: Stable}
	return l
}
func (l *hostLab) start() Viewer {
	l.Helper()
	plan, e := l.m.Review(l.a, "chat", l.spec)
	if e != nil {
		l.Fatal(e)
	}
	if bytes.Contains(encode(plan), []byte("synthetic-only")) {
		l.Fatal("leak")
	}
	b, p, e := l.m.Start(l.Context(), l.a, plan.ID, true)
	if e != nil || p.Version != int(l.spec.Preference) {
		l.Fatal(e)
	}
	v, e := l.m.Attach(b, l.a.Actor)
	if e != nil {
		l.Fatal(e)
	}
	return v
}

func TestAdmissionAndLease(t *testing.T) {
	l := host(t)
	first, e := l.m.Review(l.a, "chat", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	if _, _, e = l.m.Start(t.Context(), l.a, first.ID, false); e != ErrDenied {
		t.Fatal("implicit trust")
	}
	second, e := l.m.Review(l.a, "chat", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	var wg sync.WaitGroup
	results := make(chan Binding, 2)
	for _, ticket := range []string{first.ID, second.ID} {
		wg.Go(func() {
			b, _, err := l.m.Start(t.Context(), l.a, ticket, true)
			if err == nil {
				results <- b
			} else if err != ErrConflict {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	close(results)
	if len(results) != 1 {
		t.Fatal("duplicate owner")
	}
	b := <-results
	if _, e := l.m.Attach(b, "other"); e != ErrStale {
		t.Fatal("foreign viewer")
	}
	v, e := l.m.Attach(b, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	if e = l.m.Detach(v, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	if e = l.m.Heartbeat(v, l.a.Actor); e != ErrStale {
		t.Fatal("detached viewer")
	}
	v, e = l.m.Attach(b, l.a.Actor)
	if e != nil {
		t.Fatal("job stopped", e)
	}
	l.clock.Add(int64((2 * time.Minute) / time.Millisecond))
	if e = l.m.Heartbeat(v, l.a.Actor); e != ErrStale {
		t.Fatal("late lease")
	}
	if e = l.m.Stop(t.Context(), b, l.a.Actor); e != nil {
		t.Fatal(e)
	}
}

func TestReviewedBinaryAndGrants(t *testing.T) {
	l := host(t)
	l.spec.Program = filepath.Join(l.a.Workspace, "example")
	if e := os.WriteFile(l.spec.Program, []byte("placeholder"), 0700); e != nil {
		t.Fatal(e)
	}
	p, e := l.m.Review(l.a, "job", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	if e = os.WriteFile(l.spec.Program, []byte("modified"), 0700); e != nil {
		t.Fatal(e)
	}
	if _, _, e = l.m.Start(t.Context(), l.a, p.ID, true); e != ErrStale {
		t.Fatal("swapped executable", e)
	}
	p, e = l.m.Review(l.a, "job", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	l.clock.Add(61000)
	if _, _, e = l.m.Start(t.Context(), l.a, p.ID, true); e != ErrStale {
		t.Fatal("expired ticket")
	}
	p, e = l.m.Review(l.a, "job", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	l.revoke()
	if _, _, e = l.m.Start(t.Context(), l.a, p.ID, true); e != ErrDenied {
		t.Fatal("revoked grant")
	}
	other := l.m.cfg
	other.Full = false
	if _, e := NewManager(other); e != ErrDenied {
		t.Fatal("link-only launch")
	}
}

func TestReceiptLifecycleAndDisconnect(t *testing.T) {
	l := host(t)
	v := l.start()
	actor := l.a.Actor
	if _, e := l.m.dispatch(t.Context(), v, actor, "init", "session/new", encode(map[string]any{"cwd": l.a.Workspace, "mcpServers": []any{}})); e != nil {
		t.Fatal(e)
	}
	if state, e := l.m.receipt(v, actor, "init"); e != nil || state != "response" {
		t.Fatal(state, e)
	}
	l.m.mu.Lock()
	job := l.m.jobs["chat"]
	l.m.mu.Unlock()
	pos := job.process.conn.Snapshot().Cursor
	wait := make(chan error, 1)
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	go func() {
		_, err := l.m.dispatch(ctx, v, actor, "once", "session/prompt", jsontext.Value(`{"sessionId":"local-example","prompt":[{"type":"text","text":"private-canary"}]}`))
		wait <- err
	}()
	for {
		events, e := l.m.Events(ctx, v, actor, pos)
		if e != nil {
			t.Fatal(e)
		}
		pos = events[len(events)-1].Cursor
		if events[len(events)-1].Kind == "request" {
			break
		}
	}
	if _, e := l.m.dispatch(ctx, v, actor, "once", "session/prompt", jsontext.Value(`{}`)); e != ErrConflict {
		t.Fatal("nonce reused", e)
	}
	if _, e := l.m.Snapshot(v, "other"); e != ErrStale {
		t.Fatal("unexpected access")
	}
	l.revoke()
	select {
	case <-job.completed:
	case <-ctx.Done():
		t.Fatal("not stopped")
	}
	var unsettled *Unconfirmed
	if !errors.As(<-wait, &unsettled) {
		t.Fatal("missing uncertain state")
	}
	if e := l.m.Close(); e != nil {
		t.Fatal(e)
	}
	j, e := openJournal(l.m.cfg.State)
	if e != nil {
		t.Fatal(e)
	}
	defer j.db.Close()
	if state, e := j.receipt(job.owner, "once"); e != nil || state != "unconfirmed" {
		t.Fatal(state, e)
	}
	if e = j.reserve(job.owner, "once", "another"); e != ErrConflict {
		t.Fatal(e)
	}
	b, e := os.ReadFile(filepath.Join(l.m.cfg.State, "receipts.db"))
	if e != nil || bytes.Contains(b, []byte("private-canary")) {
		t.Fatal("private content written")
	}
}

func TestTwoHostOwnersAndWorkspaceChange(t *testing.T) {
	l := host(t)
	v := l.start()
	second, e := NewManager(l.m.cfg)
	if e != nil {
		t.Fatal(e)
	}
	defer second.Close()
	plan, e := second.Review(l.a, "chat", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	if _, _, e = second.Start(t.Context(), l.a, plan.ID, true); e != ErrConflict {
		t.Fatal("duplicate admission")
	}
	if e = os.Rename(l.a.Workspace, l.a.Workspace+"-old"); e != nil {
		t.Fatal(e)
	}
	if e = os.Mkdir(l.a.Workspace, 0700); e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.dispatch(t.Context(), v, l.a.Actor, "try", "session/new", jsontext.Value("{}")); e != ErrDenied {
		t.Fatal(e)
	}
}

func TestLocalAccess(t *testing.T) {
	dir, e := filepath.EvalSymlinks(t.TempDir())
	if e != nil {
		t.Fatal(e)
	}
	s := NewLocal(dir, "1", true)
	defer s.Close()
	const token = "abcdefghijkl"
	handler := security.AuthMiddleware(token, s)
	post := func(op string, payload any, auth bool, address, origin string, want int) []byte {
		t.Helper()
		req := httptest.NewRequest(http.MethodPost, "/api/acp/"+op, bytes.NewReader(encode(payload)))
		req.RemoteAddr = address
		if auth {
			req.Header.Set(security.BuildFramedHeader(token), "1")
		}
		if origin != "" {
			req.Header.Set("Origin", origin)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s: %d %s", op, w.Code, w.Body)
		}
		return w.Body.Bytes()
	}
	const addr = "127.0.0.1:4262"
	q := localRequest{Contract: 1, Chat: "test"}
	post("inspect", q, false, addr, "", 401)
	post("inspect", q, true, "192.0.2.1:3344", "", 403)
	post("inspect", q, true, addr, "https://example.invalid", 403)
	post("inspect", q, true, addr, "", 200)
	post("review", map[string]any{"contract": 1, "program": "forbidden"}, true, addr, "", 400)
	if entries, _ := os.ReadDir(dir); len(entries) > 0 {
		t.Fatal("passive discovery started service")
	}
	var review Review
	if e := json.Unmarshal(post("review", q, true, addr, "", 200), &review); e != nil {
		t.Fatal(e)
	}
	q.Review = review.ID
	post("start", q, true, addr, "", 403)
	q.Trust = true
	var started struct {
		Viewer Viewer `json:"viewer"`
	}
	if e := json.Unmarshal(post("start", q, true, addr, "", 200), &started); e != nil {
		t.Fatal(e)
	}
	q.Viewer = started.Viewer
	post("snapshot", q, true, addr, "", 200)
	post("stop", q, true, addr, "", 200)
	post("snapshot", q, true, addr, "", 409)
}
