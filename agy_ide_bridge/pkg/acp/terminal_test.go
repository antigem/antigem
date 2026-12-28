package acp

import (
	"bufio"
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"
	"unicode/utf8"
)

func runTerminalChild(mode string) int {
	switch mode {
	case "stream":
		if len(os.Args) != 4 || os.Args[3] != "one argument" || os.Getenv("TEST_ACP_NAME") != "literal value" || os.Getenv("ACP_DO_NOT_INHERIT") != "" {
			return 3
		}
		fmt.Print(strings.Repeat("x", 256<<10))
		fmt.Fprint(os.Stderr, "é😁done")
		return 0
	case "tree":
		prog, _ := os.Executable()
		child := exec.Command(prog, "--acp-terminal-child", "wait")
		child.Stdout = os.Stdout
		if child.Start() != nil {
			return 8
		}
		fmt.Printf("PID %d\n", child.Process.Pid)
		return 0
	case "wait":
		fmt.Println("waiting")
		time.Sleep(30 * time.Second)
		return 0
	}
	return 2
}

func runTerminalPeer() int {
	type obj = map[string]any
	reader := bufio.NewReader(os.Stdin)
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	update := func(o obj) {
		send(frame{Method: "session/update", Params: encode(obj{"sessionId": "work", "update": o})})
	}
	var version int
	var cwd, id string
	var prompt jsontext.Value
	request := func(method string, x int) {
		send(frame{ID: encode(x), Method: "terminal/" + method, Params: encode(obj{"sessionId": "work", "terminalId": id})})
	}
	for {
		line, e := readFrame(reader, 2<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(line, &m) != nil {
			return 1
		}
		var q struct {
			Version int              `json:"protocolVersion"`
			Cwd     string           `json:"cwd"`
			Prompt  []jsontext.Value `json:"prompt"`
			Caps    struct {
				Terminal bool `json:"terminal"`
			} `json:"clientCapabilities"`
		}
		if m.Params != nil && json.Unmarshal(m.Params, &q) != nil {
			return 3
		}
		respond := func(o obj) { send(frame{ID: m.ID, Result: encode(o)}) }
		switch m.Method {
		case "initialize":
			version = q.Version
			if version == 1 {
				if !q.Caps.Terminal {
					return 4
				}
				respond(obj{"protocolVersion": 1})
			} else {
				if q.Caps.Terminal {
					return 5
				}
				respond(obj{"protocolVersion": 2, "info": obj{"name": "Job test", "version": "1"}, "capabilities": obj{"session": obj{}}})
			}
		case "session/new":
			cwd = q.Cwd
			respond(obj{"sessionId": "work"})
		case "session/prompt":
			prompt = m.ID
			if version == 1 {
				prog, e := os.Executable()
				if e != nil {
					return 6
				}
				send(frame{ID: encode(1), Method: "terminal/create", Params: encode(obj{"sessionId": "work", "command": prog, "args": []string{"--acp-terminal-child", "stream", "one argument"}, "cwd": cwd, "env": []obj{{"name": "TEST_ACP_NAME", "value": "literal value"}}, "outputByteLimit": 9})})
			} else {
				respond(obj{"messageId": "input"})
				update(obj{"sessionUpdate": "state_update", "state": "running", "background": []any{}})
				update(obj{"sessionUpdate": "user_message", "messageId": "input", "content": q.Prompt})
				update(obj{"sessionUpdate": "tool_call_update", "toolCallId": "task", "title": "Paused job", "status": "paused", "capabilities": obj{"cancel": obj{}}, "content": []obj{{"type": "terminal", "terminalId": "tty"}}})
				terminal := func(cols int) {
					update(obj{"sessionUpdate": "terminal_update", "terminalId": "tty", "command": "example", "cwd": cwd, "size": obj{"cols": cols, "rows": 24}, "capabilities": obj{"cancel": obj{}}})
				}
				terminal(90)
				for _, s := range []string{"\x1b]52;c;", "inert\x07hello \xf0\x9f", "\x98\x87"} {
					update(obj{"sessionUpdate": "terminal_output_chunk", "terminalId": "tty", "data": base64.StdEncoding.EncodeToString([]byte(s))})
				}
				terminal(100)
				update(obj{"sessionUpdate": "state_update", "state": "idle", "stopReason": "end_turn", "background": []obj{{"type": "terminal", "terminalId": "tty"}, {"type": "tool_call", "toolCallId": "task"}}})
			}
		case "terminal/cancel":
			respond(obj{})
			time.Sleep(80 * time.Millisecond)
			update(obj{"sessionUpdate": "terminal_update", "terminalId": "tty", "exitStatus": obj{"signal": "SIGTERM"}})
		case "tool_call/cancel":
			respond(obj{})
			update(obj{"sessionUpdate": "tool_call_update", "toolCallId": "task", "status": "cancelled"})
		case "":
			if m.Error != nil {
				return 7
			}
			switch string(m.ID) {
			case "1":
				var r struct {
					ID string `json:"terminalId"`
				}
				if json.Unmarshal(m.Result, &r) != nil || r.ID == "" {
					return 8
				}
				id = r.ID
				request("wait_for_exit", 2)
			case "2":
				var status terminalExit
				if json.Unmarshal(m.Result, &status) != nil || status.ExitCode == nil || *status.ExitCode != 0 {
					return 9
				}
				request("output", 3)
			case "3":
				var result terminalOutput
				if json.Unmarshal(m.Result, &result) != nil || !result.Truncated || result.Exit == nil || result.Output != "😁done" {
					return 10
				}
				update(obj{"sessionUpdate": "tool_call", "toolCallId": "start", "title": "Process", "kind": "execute", "status": "completed", "content": []obj{{"type": "terminal", "terminalId": id}}})
				request("release", 4)
			case "4":
				update(obj{"sessionUpdate": "agent_message_chunk", "content": obj{"type": "text", "text": "Done"}})
				send(frame{ID: prompt, Result: encode(obj{"stopReason": "end_turn"})})
			}
		}
	}
}

func TestTerminalTailBoundaries(t *testing.T) {
	data := []byte(strings.Repeat("01234😇ç", 300) + "💡end")
	for limit := 0; limit < 41; limit++ {
		for step := 1; step < 90; step += 7 {
			tail := terminalTail{buf: make([]byte, limit)}
			for i := 0; i < len(data); i += step {
				b := data[i:min(i+step, len(data))]
				tail.Write(b)
				s, _ := tail.tail(limit)
				if !utf8.ValidString(s) || len(s) > limit {
					t.Fatal("invalid prefix")
				}
			}
			tail.finish()
			got, truncated := tail.tail(limit)
			want := data[len(data)-limit:]
			for len(want) > 0 && !utf8.RuneStart(want[0]) {
				want = want[1:]
			}
			if !truncated || got != string(want) {
				t.Fatalf("limit %d step %d got %q want %q", limit, step, got, want)
			}
		}
	}
	tail := terminalTail{buf: make([]byte, 128)}
	tail.Write([]byte{0, 255, 'a', 0xf0})
	tail.finish()
	if got, trim := tail.tail(128); trim || got != "\x00\ufffda\ufffd" {
		t.Fatal("bad bytes", got)
	}
}

func TestTerminalPlanScope(t *testing.T) {
	l, v, _ := decisionHarness(t, Stable)
	r, e := l.m.accountOwner(v, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	base := terminalCreate{Session: "local-example", Command: l.spec.Program}
	if _, e := planTerminal(r, base, []string{l.a.Workspace}); e != nil {
		t.Fatal(e)
	}
	for _, bad := range []terminalCreate{
		{Session: base.Session, Command: base.Command, Cwd: filepath.Dir(l.a.Workspace)},
		{Session: base.Session, Command: base.Command, Cwd: "."},
		{Session: base.Session, Command: "no-acp-executable"},
		{Session: base.Session, Command: base.Command, Args: []string{"--api-key", "x"}},
		{Session: base.Session, Command: base.Command, Env: []terminalVariable{{"API_TOKEN", "unsafe"}}},
		{Session: base.Session, Command: base.Command, Env: []terminalVariable{{"LD_PRELOAD", "loader"}}},
		{Session: base.Session, Command: base.Command, Env: []terminalVariable{{"X", "a"}, {"X", "b"}}},
	} {
		if _, e := planTerminal(r, bad, []string{l.a.Workspace}); e == nil {
			t.Fatal("unexpected command")
		}
	}
	if _, e := planTerminal(r, base, []string{filepath.Join(l.a.Workspace, "missing")}); e == nil {
		t.Fatal("missing cwd")
	}
}

func terminalHarness(t *testing.T) (*hostLab, Viewer, *Conn) {
	l := host(t)
	l.spec.Features = ClientFeatures{Terminal: true}
	v := l.start()
	if _, e := l.m.createSession(t.Context(), v, l.a); e != nil {
		t.Fatal(e)
	}
	r, e := l.m.accountOwner(v, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	return l, v, r.process.conn
}

func terminalApproval(t *testing.T, l *hostLab, v Viewer, c *Conn, mode string) localRequest {
	t.Helper()
	q := terminalCreate{Session: "local-example", Command: l.spec.Program, Args: []string{"--acp-terminal-child", mode, "one argument"}, Env: []terminalVariable{{"TEST_ACP_NAME", "literal value"}}}
	if e := c.receive(encode(frame{RPC: "2.0", ID: encode(17), Method: "terminal/create", Params: encode(q)})); e != nil {
		t.Fatal(e)
	}
	box, e := l.m.decisions(v, l.a.Actor)
	if e != nil || len(box.Pending) != 1 {
		t.Fatal("approval", e)
	}
	d := box.Pending[0]
	input := localRequest{Viewer: v, Trust: true, Ticket: d.Ticket, Answer: DecisionReply{Proof: d.Proof}}
	call := func(op string) (any, error) { return l.m.terminalOperation(t.Context(), op, input, l.a.Actor) }
	review, e := call("terminal_review")
	if e != nil {
		t.Fatal("review", e)
	}
	offer := review.(TerminalReview)
	if offer.Directory != l.a.Workspace || len(offer.Args) != 3 || offer.Environment["TEST_ACP_NAME"] != "literal value" || offer.Environment["ACP_DO_NOT_INHERIT"] != "" {
		t.Fatal("review fields")
	}
	input.Job = TerminalAction{Review: offer.ID, Account: true}
	if _, e = call("terminal_start"); !errors.Is(e, ErrDenied) {
		t.Fatal("missing network confirmation", e)
	}
	input.Job.Network = true
	return input
}

func startJob(t *testing.T, l *hostLab, v Viewer, c *Conn, mode string) *terminalJob {
	t.Helper()
	input := terminalApproval(t, l, v, c, mode)
	out, e := l.m.terminalOperation(t.Context(), "terminal_start", input, l.a.Actor)
	if e != nil {
		t.Fatal("terminal start", e)
	}
	if _, e = l.m.terminalOperation(t.Context(), "terminal_start", input, l.a.Actor); e == nil {
		t.Fatal("duplicate approval")
	}
	row := out.(TerminalRow)
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.terminals.jobs[row.ID]
}

func awaitJob(t *testing.T, job *terminalJob) {
	t.Helper()
	select {
	case <-job.done:
	case <-time.After(7 * time.Second):
		t.Fatal("job still running")
	}
}
func TestTerminalOutputAndDescendants(t *testing.T) {
	l, v, c := terminalHarness(t)
	job := startJob(t, l, v, c, "stream")
	awaitJob(t, job)
	result := job.snapshot(9)
	if result.Exit == nil || result.Exit.ExitCode == nil || *result.Exit.ExitCode != 0 || result.Output != "😁done" || !result.Truncated {
		t.Fatal("exit or output", result)
	}
	other := startJob(t, l, v, c, "tree")
	awaitJob(t, other)
	row := other.row()
	if row.Interrupted || row.Live || row.Exit == nil {
		t.Fatal("descendant held output pipe", row)
	}
	var pid int
	if _, e := fmt.Sscanf(other.snapshot(maxTerminalBytes).Output, "PID %d", &pid); e != nil || pid < 1 {
		t.Fatal("no descendant")
	}
	if runtime.GOOS == "linux" {
		deadline := time.Now().Add(time.Second)
		for {
			status, e := os.ReadFile(fmt.Sprintf("/proc/%d/status", pid))
			if os.IsNotExist(e) || bytes.Contains(status, []byte("State:\tZ")) {
				break
			}
			if time.Now().After(deadline) {
				t.Fatal("descendant alive")
			}
			time.Sleep(10 * time.Millisecond)
		}
	}
}

func TestTerminalCancelWaitAndRelease(t *testing.T) {
	l, v, c := terminalHarness(t)
	for _, op := range []string{"kill", "release"} {
		job := startJob(t, l, v, c, "wait")
		row := job.row()
		call := func(id int, method, session string) {
			t.Helper()
			data := map[string]string{"sessionId": session, "terminalId": row.ID}
			if e := c.receive(encode(frame{RPC: "2.0", ID: encode(id), Method: "terminal/" + method, Params: encode(data)})); e != nil {
				t.Fatal(e)
			}
		}
		call(33, "kill", "wrong")
		call(34, "wait_for_exit", row.Session)
		call(35, "output", row.Session)
		if e := c.receive(encode(frame{RPC: "2.0", Method: "$/cancel_request", Params: encode(map[string]int{"requestId": 34})})); e != nil {
			t.Fatal(e)
		}
		if !job.row().Live || c.Snapshot().Metrics.Callbacks != 0 {
			t.Fatal("wait cancellation killed process or leaked wait")
		}
		call(36, "wait_for_exit", row.Session)
		call(37, op, row.Session)
		awaitJob(t, job)
		if job.row().Live || job.row().Exit == nil || runtime.GOOS != "windows" && job.row().Exit.Signal == nil {
			t.Fatal("missing status")
		}
		if op == "kill" {
			if job.row().Released {
				t.Fatal("kill also released")
			}
			call(38, "wait_for_exit", row.Session)
			call(39, "output", row.Session)
			call(40, "release", row.Session)
		}
		call(41, "release", row.Session)
		call(42, "output", row.Session)
		if !job.row().Released {
			t.Fatal("not released")
		}
		q := localRequest{Viewer: v, Job: TerminalAction{Session: row.Session, ID: row.ID}}
		if _, e := l.m.terminalOperation(t.Context(), "terminal_output", q, l.a.Actor); e != nil {
			t.Fatal("released display lost", e)
		}
		q.Trust = true
		q.Choice = "kill"
		if _, e := l.m.terminalOperation(t.Context(), "terminal_signal", q, l.a.Actor); !errors.Is(e, ErrTerminalGone) {
			t.Fatal("signalled expired handle", e)
		}
	}
}

func TestTerminalDetachRevokeStopAndReceipt(t *testing.T) {
	l, v, c := terminalHarness(t)
	job := startJob(t, l, v, c, "wait")
	if e := l.m.Detach(v, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	if !job.row().Live || !c.hasTerminals() {
		t.Fatal("detach killed job")
	}
	v, e := l.m.Attach(v.Binding, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	approval := terminalApproval(t, l, v, c, "wait")
	if _, e = l.m.terminalOperation(t.Context(), "terminal_withdraw", localRequest{Viewer: v, Trust: true}, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.terminalOperation(t.Context(), "terminal_start", approval, l.a.Actor); e == nil {
		t.Fatal("revoked command")
	}
	awaitJob(t, job)
	if e := l.m.journal.noteTerminal(job.owner, TerminalRow{ID: "prior", PID: 1234, State: "running"}); e != nil {
		t.Fatal(e)
	}
	view, e := l.m.terminalOperation(t.Context(), "terminal_jobs", localRequest{Viewer: v}, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	records := view.(TerminalList)
	if records.Enabled || len(records.Prior) != 1 || !records.Prior[0].Interrupted || records.Prior[0].Live {
		t.Fatal("uncertain receipt")
	}
	entries, e := l.m.journal.terminalHistory("foreign")
	if e != nil || len(entries) > 0 {
		t.Fatal("cross-account lookup", e)
	}
}

func TestTerminalDisconnectStopsCommand(t *testing.T) {
	l, v, c := terminalHarness(t)
	job := startJob(t, l, v, c, "wait")
	if err := l.m.Stop(t.Context(), v.Binding, l.a.Actor); err != nil {
		t.Fatal(err)
	}
	awaitJob(t, job)
	if job.row().Live || job.row().Exit == nil {
		t.Fatal("orphaned command")
	}
}

func TestLiveItemPatchesAndChildCancellation(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	c := f.c
	c.mu.Lock()
	c.managed = true
	c.controls.session = "root"
	if c.activity == nil {
		c.activity = &activityBook{}
	}
	if e := c.activity.register("root"); e != nil {
		c.mu.Unlock()
		t.Fatal(e)
	}
	c.mu.Unlock()
	update := func(session, raw string) {
		t.Helper()
		if e := c.receive(encode(frame{RPC: "2.0", Method: "session/update", Params: encode(map[string]any{"sessionId": session, "update": jsontext.Value(raw)})})); e != nil {
			t.Fatal(e)
		}
	}
	update("root", `{"sessionUpdate":"subagent_update","sessionId":"child"}`)
	update("child", `{"sessionUpdate":"tool_call_update","toolCallId":"same","status":"paused","capabilities":{"cancel":{}}}`)
	update("child", `{"sessionUpdate":"terminal_update","terminalId":"same","capabilities":{"cancel":{}}}`)
	update("root", `{"sessionUpdate":"state_update","state":"idle","background":[{"type":"terminal","terminalId":"same"}]}`)
	lookup := func(kind string) LiveItem {
		c.mu.Lock()
		defer c.mu.Unlock()
		return *c.items[liveItemID{"child", kind, "same"}]
	}
	tool, terminal := lookup("tool_call"), lookup("terminal")
	if tool.Status != "paused" || tool.Token == "" || terminal.Token == "" || tool.Token == terminal.Token {
		t.Fatal("scope or status")
	}
	action := TerminalAction{Session: "child", Kind: "terminal", ID: "same", Review: terminal.Token}
	update("child", `{"sessionUpdate":"terminal_update","terminalId":"same","capabilities":null}`)
	if _, e := c.beginItem(action); e == nil {
		t.Fatal("revoked marker used")
	}
	update("child", `{"sessionUpdate":"terminal_update","terminalId":"same","capabilities":{"cancel":{}}}`)
	action.Review = lookup("terminal").Token
	update("child", `{"sessionUpdate":"terminal_update","terminalId":"same","size":{"cols":80,"rows":40}}`)
	pending, e := c.beginItem(action)
	if e != nil {
		t.Fatal(e)
	}
	sent := f.read()
	if sent.Method != "terminal/cancel" || !bytes.Contains(sent.Params, []byte(`"sessionId":"child"`)) {
		t.Fatal("wrong target")
	}
	f.write(`{"jsonrpc":"2.0","id":` + string(sent.ID) + `,"result":{}}`)
	if _, e := pending.await(f.ctx); e != nil {
		t.Fatal(e)
	}
	if !lookup("terminal").Requested || lookup("terminal").Final {
		t.Fatal("acceptance counted as exit")
	}
	if _, e := c.beginItem(action); !errors.Is(e, ErrItemGone) {
		t.Fatal("repeated attempt")
	}
	update("child", `{"sessionUpdate":"terminal_update","terminalId":"same","exitStatus":{"exitCode":0}}`)
	if !lookup("terminal").Final || lookup("tool_call").Final {
		t.Fatal("wrong completion")
	}
	if _, e := c.Do(context.Background(), Command{Contract: ContractVersion, Generation: c.generation, Method: "tool_call/cancel", Params: jsontext.Value(`{"sessionId":"root","toolCallId":"same"}`)}); !errors.Is(e, ErrItemGone) {
		t.Fatal("unreviewed dispatch", e)
	}
}
