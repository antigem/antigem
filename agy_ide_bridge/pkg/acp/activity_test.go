package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"testing"
	"time"
)

func activityFixture(t *testing.T) (*activityBook, func(string, string)) {
	t.Helper()
	a := &activityBook{}
	if err := a.register("root"); err != nil {
		t.Fatal(err)
	}
	return a, func(id, update string) {
		t.Helper()
		if err := a.update(encode(map[string]any{"sessionId": id, "update": jsontext.Value(update)})); err != nil {
			t.Fatal(err)
		}
	}
}

func expectHeld(t *testing.T, p *insertion) {
	t.Helper()
	select {
	case reason := <-p.outcome:
		t.Fatal("premature or duplicate completion", reason)
	default:
	}
}

func expectResult(t *testing.T, p *insertion, reason string) {
	t.Helper()
	select {
	case value := <-p.outcome:
		if value != reason {
			t.Fatalf("got %q", value)
		}
	default:
		t.Fatal("no completion")
	}
}

const runUpdate = `{"sessionUpdate":"state_update","state":"running"}`
const idleUpdate = `{"sessionUpdate":"state_update","state":"idle","stopReason":"end_turn","background":[]}`
const userUpdate = `{"sessionUpdate":"user_message","messageId":"u1","content":[{"type":"text","text":"sample"}]}`
const inserted = `{"messageId":"u1"}`

func TestAcknowledgmentIsNotCompletion(t *testing.T) {
	for _, order := range []string{"echo-first", "response-first", "idle-before-response"} {
		t.Run(order, func(t *testing.T) {
			a, apply := activityFixture(t)
			p := newInsertion()
			a.prompt = p
			ack := func() {
				if err := p.ack(jsontext.Value(inserted)); err != nil {
					t.Fatal(err)
				}
			}
			if order == "response-first" {
				ack()
			}
			apply("root", userUpdate)
			if order == "echo-first" {
				ack()
			}
			apply("root", runUpdate)
			apply("root", `{"sessionUpdate":"state_update","state":"requires_action"}`)
			apply("root", runUpdate)
			expectHeld(t, p)
			apply("root", idleUpdate)
			if order == "idle-before-response" {
				expectHeld(t, p)
				ack()
			}
			expectResult(t, p, "end_turn")
			apply("root", idleUpdate)
			apply("root", runUpdate)
			apply("root", idleUpdate)
			expectHeld(t, p)
			if a.nodes["root"].Epoch != 2 {
				t.Fatal("duplicate epoch")
			}
		})
	}
}

func TestHeldPromptAcrossEarlierWork(t *testing.T) {
	a, apply := activityFixture(t)
	apply("root", runUpdate)
	p := newInsertion()
	a.prompt = p
	apply("root", idleUpdate)
	expectHeld(t, p)
	apply("root", userUpdate)
	if e := p.ack(jsontext.Value(inserted)); e != nil {
		t.Fatal(e)
	}
	expectHeld(t, p)
	apply("root", runUpdate)
	apply("root", `{"sessionUpdate":"state_update","state":"unknown"}`)
	expectHeld(t, p)
	apply("root", `{"sessionUpdate":"state_update","state":"idle","stopReason":"error","error":{"code":-32000,"message":"test"},"background":[{"type":"terminal","terminalId":"x"}]}`)
	expectResult(t, p, "error")
	snap := a.snapshot()
	if len(snap["root"].Background) != 1 {
		t.Fatal("lost background activity")
	}
	apply("root", `{"sessionUpdate":"state_update","state":"idle"}`)
	if a.nodes["root"].Background != nil {
		t.Fatal("unknown treated as empty")
	}
	expectHeld(t, p)
}

func TestOpaqueChildrenAndAttribution(t *testing.T) {
	a, apply := activityFixture(t)
	apply("root", runUpdate)
	apply("root", `{"sessionUpdate":"subagent_update","sessionId":"a","capabilities":{"cancel":{}}}`)
	apply("a", `{"sessionUpdate":"subagent_update","sessionId":"b"}`)
	apply("b", runUpdate)
	apply("b", idleUpdate)
	apply("a", `{"sessionUpdate":"session_message","messageId":"m","recipientSessionId":"b"}`)
	if a.nodes["root"].State != "running" || !a.nodes["a"].CanCancel || a.nodes["b"].Parent != "a" {
		t.Fatal("wrong owner")
	}
	apply("root", `{"sessionUpdate":"subagent_update","sessionId":"a","capabilities":null}`)
	if a.nodes["a"].CanCancel {
		t.Fatal("withdrawal ignored")
	}
	for _, invalid := range []string{
		`{"sessionId":"b","update":{"sessionUpdate":"subagent_update","sessionId":"root"}}`,
		`{"sessionId":"root","update":{"sessionUpdate":"subagent_update","sessionId":"b"}}`,
		`{"sessionId":"new","update":{"sessionUpdate":"state_update","state":"idle"}}`,
	} {
		if a.update(jsontext.Value(invalid)) != ErrProtocol {
			t.Fatal("unknown or changed parent")
		}
	}
}

func TestPreviewBaselineAndReplay(t *testing.T) {
	l := host(t)
	l.spec.Preference = PreviewOnly
	v := l.start()
	session, err := l.m.createSession(t.Context(), v, l.a)
	if err != nil {
		t.Fatal(err)
	}
	view, err := l.m.Snapshot(v, l.a.Actor)
	if err != nil || view.Dialect != 2 || view.Sessions[session].State != "idle" {
		t.Fatal(view, err)
	}
	call := func(method string, params any) jsontext.Value {
		t.Helper()
		b, e := l.m.dispatch(t.Context(), v, l.a.Actor, method, method, encode(params))
		if e != nil {
			t.Fatal(e)
		}
		return b
	}
	var listing struct {
		Sessions []struct {
			ID string `json:"sessionId"`
		} `json:"sessions"`
	}
	if json.Unmarshal(call("session/list", map[string]any{}), &listing) != nil || len(listing.Sessions) != 1 || listing.Sessions[0].ID != session {
		t.Fatal("invalid listing")
	}
	call("session/close", map[string]string{"sessionId": session})
	call("session/resume", map[string]any{"sessionId": session, "cwd": l.a.Workspace, "replayFrom": map[string]string{"type": "start"}})
	events, err := l.m.Events(t.Context(), v, l.a.Actor, view.Cursor)
	if err != nil {
		t.Fatal(err)
	}
	var marker, snapshot int
	for i, e := range events {
		if e.Method != "session/update" {
			continue
		}
		var msg struct {
			Update struct {
				Kind string `json:"sessionUpdate"`
			} `json:"update"`
		}
		if json.Unmarshal(e.Params, &msg) != nil {
			t.Fatal("bad update")
		}
		switch msg.Update.Kind {
		case "replay_complete":
			marker = i
		case "state_update":
			snapshot = i
		}
	}
	if marker == 0 || snapshot <= marker {
		t.Fatal("replay not delimited")
	}
}

func TestHeldCancellationAndError(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	f.c.mu.Lock()
	f.c.activity = &activityBook{}
	f.c.activity.register("s")
	f.c.mu.Unlock()
	ctx, cancel := context.WithTimeout(f.ctx, time.Second)
	defer cancel()
	done := f.ask(ctx, "session/prompt")
	_ = f.read()
	_, e := f.c.Do(ctx, Command{ContractVersion, f.c.Generation(), "session/cancel", jsontext.Value(`{"sessionId":"s"}`)})
	if e != nil {
		t.Fatal(e)
	}
	if m := f.read(); m.Method != "session/cancel" {
		t.Fatal("missing cancel")
	}
	f.write(`{"jsonrpc":"2.0","id":"c2","error":{"code":-32800,"message":"held prompt cancelled"}}`)
	var fault *Fault
	if r := <-done; !errors.As(r.err, &fault) || fault.Code != -32800 {
		t.Fatal("wrong pre-insertion outcome")
	}
}

func TestPreviewAndV1RemainIndependent(t *testing.T) {
	l := host(t)
	stable := l.start()
	l.spec.Preference = PreviewOnly
	p, e := l.m.Review(l.a, "preview", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	b, info, e := l.m.Start(t.Context(), l.a, p.ID, true)
	if e != nil || info.Version != 2 {
		t.Fatal(info.Version, e)
	}
	other, e := l.m.Attach(b, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	for _, v := range []Viewer{stable, other} {
		if _, e = l.m.createSession(t.Context(), v, l.a); e != nil {
			t.Fatal(e)
		}
		if e = l.m.submit(v, l.a.Actor, "same", "one"); e != nil {
			t.Fatal(e)
		}
	}
	if _, e = l.m.Events(t.Context(), stable, l.a.Actor, Cursor{Generation: b.Generation}); e != ErrStale {
		t.Fatal(e)
	}
	if e = l.m.Stop(t.Context(), other.Binding, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	snap, e := l.m.Snapshot(stable, l.a.Actor)
	if e != nil || snap.Dialect != 1 || snap.Closed {
		t.Fatal(e)
	}
	if e = l.m.cancelTurn(stable, l.a.Actor, "same"); e != nil {
		t.Fatal(e)
	}
}

func TestChildMethodsStayRestricted(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	book, apply := activityFixture(t)
	apply("root", `{"sessionUpdate":"subagent_update","sessionId":"child"}`)
	f.c.mu.Lock()
	f.c.activity = book
	f.c.mu.Unlock()
	call := func(name string) error {
		_, e := f.c.Do(f.ctx, Command{ContractVersion, f.c.Generation(), name, jsontext.Value(`{"sessionId":"child"}`)})
		return e
	}
	for _, method := range []string{"session/close", "session/prompt", "session/resume", "session/cancel", "session/set_config_option"} {
		if e := call(method); e != ErrDenied {
			t.Fatalf("%s: %v", method, e)
		}
	}
	f.c.mu.Lock()
	book.nodes["child"].CanCancel = true
	f.c.mu.Unlock()
	if e := call("session/cancel"); e != nil {
		t.Fatal(e)
	}
	if m := f.read(); m.Method != "session/cancel" {
		t.Fatal("wrong target")
	}
}
