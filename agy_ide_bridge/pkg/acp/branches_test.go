package acp

import (
	"encoding/json/jsontext"
	"errors"
	"testing"
)

func childUpdate(t *testing.T, c *Conn, session, update string) error {
	t.Helper()
	return c.receive(encode(frame{RPC: "2.0", Method: "session/update", Params: encode(map[string]any{"sessionId": session, "update": jsontext.Value(update)})}))
}
func TestChildBranchesPatchesReplayAndCancel(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l, v, c := decisionHarness(t, pref)
		apply := func(session, u string) {
			t.Helper()
			if e := childUpdate(t, c, session, u); e != nil {
				t.Fatal(e)
			}
		}
		read := func() BranchList {
			list, e := l.m.branchOperation(localRequest{Viewer: v}, "local", false)
			if e != nil {
				t.Fatal(e)
			}
			return list
		}
		if len(read().Children) != 0 {
			t.Fatal("opaque child guessed")
		}
		apply("future", `{"sessionUpdate":"agent_message_chunk","messageId":"x","content":{"type":"text","text":"do not attribute"}}`)
		if !read().Missing || len(read().Children) != 0 {
			t.Fatal("unannounced")
		}
		apply("local-example", `{"sessionUpdate":"subagent_update","sessionId":"child","title":"Review","description":"Plan","capabilities":{"cancel":{}},"state":{"state":"running"}}`)
		apply("child", `{"sessionUpdate":"subagent_update","sessionId":"nested","state":{"state":"requires_action"}}`)
		view := read()
		if len(view.Children) != 2 || view.Children[0].Review == "" || view.Children[1].Parent != "child" || view.Children[1].Review != "" {
			t.Fatal("missing nested owner")
		}
		pending := localRequest{Viewer: v, Session: SessionRequest{ID: "child"}, Trust: true, Review: view.Children[0].Review}
		apply("local-example", `{"sessionUpdate":"subagent_update","sessionId":"child","title":null,"capabilities":null,"state":{"state":"unknown"}}`)
		if _, e := l.m.branchOperation(pending, "local", true); !errors.Is(e, ErrStale) {
			t.Fatal("stale cancel", e)
		}
		if row := read().Children[0]; row.Title != "" || row.Description != "Plan" || row.State != "unknown" {
			t.Fatal("patch", row)
		}
		apply("local-example", `{"sessionUpdate":"subagent_update","sessionId":"child","capabilities":{"cancel":{}},"state":{"state":"running"}}`)
		pending.Review = read().Children[0].Review
		if _, e := l.m.branchOperation(pending, "foreign", true); e == nil {
			t.Fatal("foreign cancellation")
		}
		if _, e := l.m.branchOperation(pending, "local", true); e != nil {
			t.Fatal("cancel", e)
		}
		if !read().Children[0].Pending || read().Children[1].Pending {
			t.Fatal("sibling cancelled")
		}
		if _, e := l.m.branchOperation(pending, "local", true); e == nil {
			t.Fatal("duplicate cancel")
		}
		apply("local-example", `{"sessionUpdate":"subagent_update","sessionId":"child","state":{"state":"idle","stopReason":"cancelled"}}`)
		if row := read().Children[0]; row.Pending || row.State != "idle" || row.Reason != "cancelled" {
			t.Fatal("missing observed idle")
		}
		if childUpdate(t, c, "nested", `{"sessionUpdate":"subagent_update","sessionId":"child"}`) == nil {
			t.Fatal("cycle")
		}
		if childUpdate(t, c, "local-example", `{"sessionUpdate":"subagent_update","sessionId":"nested"}`) == nil {
			t.Fatal("reparent")
		}
		c.mu.Lock()
		e := c.patchBranch("local-example", jsontext.Value(`{"sessionUpdate":"subagent_update","sessionId":"past","capabilities":{"cancel":{}},"state":{"state":"running"}}`), true)
		c.mu.Unlock()
		if e != nil || read().Children[2].Review != "" || !read().Children[2].Stale {
			t.Fatal("replay granted authority")
		}
	}
}

func TestChildDecisionsSurviveParentCompletion(t *testing.T) {
	l, v, c := decisionHarness(t, Stable)
	for i, session := range []string{"a", "b"} {
		if e := childUpdate(t, c, "local-example", `{"sessionUpdate":"subagent_update","sessionId":"`+session+`","capabilities":{"cancel":{}},"state":{"state":"running"}}`); e != nil {
			t.Fatal(e)
		}
		request := map[string]any{"sessionId": session, "toolCall": map[string]string{"toolCallId": "shared", "title": "Inspect"}, "options": []any{map[string]string{"optionId": "yes", "name": "Yes", "kind": "allow_once"}}}
		if e := c.receive(encode(frame{RPC: "2.0", ID: encode(i), Method: "session/request_permission", Params: encode(request)})); e != nil {
			t.Fatal(e)
		}
	}
	c.mu.Lock()
	c.wait["smanual"] = &request{method: "session/prompt", done: make(chan result, 1)}
	e := c.complete("smanual", frame{RPC: "2.0", ID: encode("manual"), Result: encode(map[string]string{"stopReason": "end_turn"})})
	c.mu.Unlock()
	if e != nil {
		t.Fatal(e)
	}
	inbox, e := l.m.decisions(v, "local")
	if e != nil || len(inbox.Pending) != 2 {
		t.Fatal("parent swallowed approvals", e)
	}
	list, e := l.m.branchOperation(localRequest{Viewer: v}, "local", false)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.branchOperation(localRequest{Viewer: v, Trust: true, Review: list.Children[0].Review, Session: SessionRequest{ID: "a"}}, "local", true); e != nil {
		t.Fatal(e)
	}
	inbox, e = l.m.decisions(v, "local")
	if e != nil || len(inbox.Pending) != 1 || inbox.Pending[0].Session != "b" {
		t.Fatal("sibling approval lost", e)
	}
	d := inbox.Pending[0]
	if _, e = l.m.resolveDecision(v, "local", d.Ticket, DecisionReply{Proof: d.Proof, Action: "select", Option: "yes"}); e != nil {
		t.Fatal("sibling answer", e)
	}
}
