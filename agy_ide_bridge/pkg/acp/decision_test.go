package acp

import (
	"bufio"
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"
)

const formSample = `{"type":"object","properties":{
	"project":{"type":"string","minLength":2,"maxLength":8,"default":"Test"},
	"date":{"type":"string","format":"date"},
	"ratio":{"type":"number","minimum":0,"maximum":1},
	"count":{"type":"integer","minimum":1,"maximum":5},
	"safe":{"type":"boolean","default":false},
	"one":{"type":"string","oneOf":[{"const":"a","title":"A"},{"const":"b","title":"B"}]},
	"many":{"type":"array","minItems":1,"maxItems":2,"items":{"anyOf":[{"const":"x","title":"One"},{"const":"y","title":"Two"}]}},
	"optionalFuture":{"type":"other"}
},"required":["project","count","one","many"]}`

func TestFormTypeAndPrivacy(t *testing.T) {
	for _, v := range []int{1, 2} {
		form, e := parseForm(jsontext.Value(formSample), v)
		if e != nil || len(form.Fields) != 7 || form.Fields[0].Key != "project" || form.Fields[4].Required {
			t.Fatal(v, e, form)
		}
		good := `{"project":"日本","count":2,"one":"b","many":["x"],"date":"2024-02-29","ratio":0.5}`
		if e = form.validate(jsontext.Value(good)); e != nil {
			t.Fatal("valid optional false absent", e)
		}
		for _, replacement := range [][2]string{
			{"日本", "a"}, {"日本", "abcdefghi"}, {`"count":2`, `"count":"2"`}, {`"count":2`, `"count":0`},
			{`"count":2`, `"count":2.5`}, {"2024-02-29", "2025-02-29"}, {"0.5", "1.5"},
			{`"b"`, `"B"`}, {`["x"]`, `[]`}, {`["x"]`, `["x","x"]`}, {`"many"`, `"extra"`},
			{`"project"`, `"safe":"false","project"`},
		} {
			bad := strings.Replace(good, replacement[0], replacement[1], 1)
			if form.validate(jsontext.Value(bad)) == nil {
				t.Fatal("bad input", bad)
			}
		}
		for _, invalid := range []string{
			`{"type":"object","properties":{"API_TOKEN":{"type":"string"}}}`,
			`{"type":"object","properties":{"answer":{"type":"string","title":"Enter your password"}}}`,
			`{"type":"object","properties":{},"required":["never"]}`,
			`{"type":"object","properties":{"field":{"type":"string","enum":["x"],"oneOf":[{"const":"x","title":"X"}]}}}`,
			`{"type":"object","properties":{"a":{"type":"unknown"}},"required":["a"]}`,
			`{"type":"object","properties":{"a":{"type":"integer","default":false}}}`,
		} {
			if _, e := parseForm(jsontext.Value(invalid), v); e == nil {
				t.Fatal("accepted unsafe form")
			}
		}
	}
	pattern := jsontext.Value(`{"type":"object","properties":{"branch":{"type":"string","pattern":"^[a-z]+$"}}}`)
	f, e := parseForm(pattern, 1)
	if e != nil || f.validate(jsontext.Value(`{"branch":"42"}`)) == nil {
		t.Fatal("v1 pattern lost")
	}
	if _, e = parseForm(pattern, 2); e == nil {
		t.Fatal("v2 pattern guessed")
	}
}

func decisionHarness(t *testing.T, v Preference) (*hostLab, Viewer, *Conn) {
	l := host(t)
	l.spec.Preference = v
	l.spec.Features = ClientFeatures{Children: true, Forms: true, URLs: true}
	l.spec.Settings = &ProfileReport{Fingerprint: "decision", Policies: map[string]bool{"persistentGrants": true}}
	l.a.Fingerprint = "decision"
	view := l.start()
	if _, err := l.m.createSession(t.Context(), view, l.a); err != nil {
		t.Fatal(err)
	}
	r, e := l.m.accountOwner(view, "local")
	if e != nil {
		t.Fatal(e)
	}
	return l, view, r.process.conn
}

func TestDecisionRaceAndCancellation(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l, v, c := decisionHarness(t, pref)
		other, e := l.m.Attach(v.Binding, "local")
		if e != nil {
			t.Fatal(e)
		}
		req := `{"jsonrpc":"2.0","id":"42","method":"session/request_permission","params":{"sessionId":"local-example","toolCall":{"toolCallId":"call","title":"Test"},"title":"Test","options":[{"kind":"allow_always","optionId":"grant","name":"Remember"}]}}`
		if e = c.receive([]byte(req)); e != nil {
			t.Fatal(e)
		}
		first, e := l.m.decisions(v, "local")
		if e != nil || len(first.Pending) != 1 {
			t.Fatal(e)
		}
		item := first.Pending[0]
		reply := DecisionReply{Proof: item.Proof, Action: "select", Option: "grant"}
		if _, e = l.m.resolveDecision(v, "local", item.Ticket, reply); !errors.Is(e, ErrDenied) {
			t.Fatal("unconfirmed persistence")
		}
		reply.Persistent = true
		if _, e = l.m.resolveDecision(v, "other", item.Ticket, reply); !errors.Is(e, ErrStale) {
			t.Fatal("actor")
		}
		out := make(chan error, 2)
		for _, viewer := range []Viewer{v, other} {
			go func() { _, e := l.m.resolveDecision(viewer, "local", item.Ticket, reply); out <- e }()
		}
		a, b := <-out, <-out
		if (a == nil) == (b == nil) {
			t.Fatal("duplicate result", a, b)
		}
		if e = c.receive([]byte(req)); e != nil {
			t.Fatal(e)
		}
		next, _ := l.m.decisions(v, "local")
		if len(next.Pending) != 1 || next.Pending[0].Ticket == item.Ticket {
			t.Fatal("ticket reuse")
		}
		if _, e = l.m.resolveDecision(v, "local", next.Pending[0].Ticket, reply); !errors.Is(e, ErrStale) {
			t.Fatal("stale proof", e)
		}
		if e = c.receive([]byte(`{"jsonrpc":"2.0","method":"$/cancel_request","params":{"requestId":"42"}}`)); e != nil {
			t.Fatal(e)
		}
		if len(c.Snapshot().Pending) != 0 {
			t.Fatal("cancelled card retained")
		}
	}
}

func TestChangedCommandAndForeignSessions(t *testing.T) {
	l, v, c := decisionHarness(t, PreviewOnly)
	request := `{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{"sessionId":"local-example","title":"Check","subject":{"type":"command","command":"check --src","cwd":"/tmp","toolCallId":"edit"},"options":[{"optionId":"go","kind":"allow_once","name":"Start"}]}}`
	if e := c.receive([]byte(strings.Replace(request, "local-example", "other", 1))); e != nil {
		t.Fatal(e)
	}
	if len(c.Snapshot().Pending) != 0 {
		t.Fatal("foreign session")
	}
	// A command subject must identify the execution directory. The
	// viewer cannot infer one from the workspace or the previous card.
	withoutCwd := strings.Replace(request, `"cwd":"/tmp",`, "", 1)
	if e := c.receive([]byte(withoutCwd)); e != nil || len(c.Snapshot().Pending) != 0 {
		t.Fatal("accepted a command without cwd", e)
	}
	if e := c.receive([]byte(request)); e != nil {
		t.Fatal(e)
	}
	inbox, e := l.m.decisions(v, "local")
	if e != nil || len(inbox.Pending) != 1 {
		t.Fatal("request", e)
	}
	d := inbox.Pending[0]
	if e = c.receive([]byte(`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"local-example","update":{"sessionUpdate":"tool_call_update","toolCallId":"edit","rawInput":{"command":"different"}}}}`)); e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.resolveDecision(v, "local", d.Ticket, DecisionReply{Proof: d.Proof, Action: "select", Option: "go"}); !errors.Is(e, ErrStale) {
		t.Fatal("changed command allowed")
	}
	for _, q := range []string{
		`{"mode":"url","message":"visit","sessionId":"local-example","url":"file:///etc/passwd","elicitationId":"evil"}`,
		`{"mode":"url","message":"visit","sessionId":"local-example","requestId":"c4","url":"https://example.org","elicitationId":"evil"}`,
		`{"mode":"form","message":"Enter a private key","sessionId":"local-example","requestedSchema":{"type":"object","properties":{}}}`,
		`{"mode":"form","message":"How?","requestId":"not-pending","requestedSchema":{"type":"object","properties":{}}}`,
	} {
		if e = c.receive(encode(frame{RPC: "2.0", ID: encode(7), Method: "elicitation/create", Params: jsontext.Value(q)})); e != nil {
			t.Fatal(e)
		}
		if len(c.Snapshot().Pending) != 0 {
			t.Fatal("bad offer")
		}
	}
}

func TestSimultaneousChildFormAndURL(t *testing.T) {
	for _, version := range []Preference{Stable, PreviewOnly} {
		l, v, c := decisionHarness(t, version)
		for _, raw := range []string{
			`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"local-example","update":{"sessionUpdate":"subagent_update","sessionId":"child"}}}`,
			`{"jsonrpc":"2.0","id":1,"method":"elicitation/create","params":{"mode":"form","message":"Details?","sessionId":"child","requestedSchema":` + formSample + `}}`,
			`{"jsonrpc":"2.0","id":"1","method":"elicitation/create","params":{"mode":"url","message":"Visit?","sessionId":"local-example","url":"https://agent.example/one?nonce=PRIVATE_URL","elicitationId":"ask"}}`,
		} {
			if e := c.receive([]byte(raw)); e != nil {
				t.Fatal(e)
			}
		}
		inbox, e := l.m.decisions(v, "local")
		if e != nil || len(inbox.Pending) != 2 {
			t.Fatal(len(inbox.Pending), e)
		}
		if bytes.Contains(encode(c.Snapshot()), []byte("PRIVATE_URL")) {
			t.Fatal("URL leaked in snapshot")
		}
		for _, d := range inbox.Pending {
			q := DecisionReply{Action: "accept", Proof: d.Proof}
			switch d.Kind {
			case "form":
				q.Values = jsontext.Value(`{"project":"Test"}`)
				if _, e = l.m.resolveDecision(v, "local", d.Ticket, q); !errors.Is(e, ErrInvalidForm) {
					t.Fatal("bad submission")
				}
				q.Values = jsontext.Value(`{"project":"Test","count":2,"one":"a","many":["x"]}`)
			case "url":
				if _, e = l.m.resolveDecision(v, "local", d.Ticket, q); !errors.Is(e, ErrDenied) {
					t.Fatal("without open")
				}
				if _, e = l.m.resolveDecision(v, "local", d.Ticket, DecisionReply{Action: "open", Proof: d.Proof}); e != nil {
					t.Fatal(e)
				}
			default:
				t.Fatal("wrong question")
			}
			if _, e = l.m.resolveDecision(v, "local", d.Ticket, q); e != nil {
				t.Fatal(e)
			}
			if _, e = l.m.resolveDecision(v, "local", d.Ticket, q); !errors.Is(e, ErrStale) {
				t.Fatal("second reply")
			}
		}
	}
}

func TestExpiredDecisionDoesNotSurvive(t *testing.T) {
	l, v, c := decisionHarness(t, Stable)
	input := `{"jsonrpc":"2.0","id":9,"method":"elicitation/create","params":{"mode":"form","sessionId":"local-example","message":"ok","requestedSchema":{"type":"object","properties":{}}}}`
	if err := c.receive([]byte(input)); err != nil {
		t.Fatal(err)
	}
	inbox, _ := l.m.decisions(v, "local")
	if len(inbox.Pending) != 1 {
		t.Fatal("not pending")
	}
	d := inbox.Pending[0]
	c.mu.Lock()
	c.incoming["i9"].decision.Expires = time.Now().Add(-time.Second).UnixMilli()
	c.mu.Unlock()
	if _, e := l.m.resolveDecision(v, "local", d.Ticket, DecisionReply{Proof: d.Proof, Action: "accept", Values: encode(struct{}{})}); !errors.Is(e, ErrStale) {
		t.Fatal(e)
	}
}

func runDecisionPeer() int {
	type obj = map[string]any
	in := bufio.NewReader(os.Stdin)
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	v := 1
	var prompt jsontext.Value
	var count int
	for {
		raw, e := readFrame(in, 1<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(raw, &m) != nil {
			return 2
		}
		switch m.Method {
		case "initialize":
			var q struct {
				V int `json:"protocolVersion"`
			}
			if json.Unmarshal(m.Params, &q) != nil {
				return 3
			}
			v = q.V
			if v == 1 {
				send(frame{ID: m.ID, Result: encode(obj{"protocolVersion": 1})})
			} else {
				send(frame{ID: m.ID, Result: encode(obj{"protocolVersion": 2, "info": obj{"name": "Approvals", "version": "1"}, "capabilities": obj{"session": obj{}}})})
			}
		case "session/new":
			send(frame{ID: m.ID, Result: encode(obj{"sessionId": "main"})})
		case "session/prompt":
			prompt = m.ID
			if v == 2 {
				send(frame{ID: m.ID, Result: encode(obj{"messageId": "post"})})
				send(frame{Method: "session/update", Params: encode(obj{"sessionId": "main", "update": obj{"sessionUpdate": "user_message", "messageId": "post", "content": []obj{{"type": "text", "text": "one"}}}})})
			}
			send(frame{Method: "session/update", Params: encode(obj{"sessionId": "main", "update": obj{"sessionUpdate": "subagent_update", "sessionId": "child"}})})
			send(frame{Method: "elicitation/create", ID: encode(2), Params: encode(obj{"sessionId": "main", "message": "How should I continue?", "mode": "form", "requestedSchema": jsontext.Value(formSample)})})
			send(frame{Method: "elicitation/create", ID: encode("2"), Params: encode(obj{"sessionId": "child", "message": "Open test website?", "mode": "url", "elicitationId": "u", "url": "https://agent.example/continue"})})
		case "":
			if m.Error != nil {
				return 4
			}
			count++
			if count == 2 {
				if v == 1 {
					send(frame{ID: prompt, Result: encode(obj{"stopReason": "end_turn"})})
				} else {
					for _, state := range []string{"running", "idle"} {
						send(frame{Method: "session/update", Params: encode(obj{"sessionId": "main", "update": obj{"sessionUpdate": "state_update", "state": state, "stopReason": "end_turn"}})})
					}
				}
			}
		}
	}
}

func TestV1PermissionUsesOnlyTheCurrentToolDescription(t *testing.T) {
	l, v, c := decisionHarness(t, Stable)
	for _, raw := range []string{
		`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"local-example","update":{"sessionUpdate":"tool_call","toolCallId":"call","title":"Review","rawInput":{"command":"do task"}}}}`,
		`{"jsonrpc":"2.0","id":101,"method":"session/request_permission","params":{"sessionId":"local-example","toolCall":{"toolCallId":"call"},"options":[{"optionId":"no","kind":"reject_once","name":"No"}]}}`,
		`{"jsonrpc":"2.0","id":102,"method":"session/request_permission","params":{"sessionId":"local-example","toolCall":{"toolCallId":"missing"},"options":[{"optionId":"no","kind":"reject_once","name":"No"}]}}`,
	} {
		if e := c.receive([]byte(raw)); e != nil {
			t.Fatal(e)
		}
	}
	view, e := l.m.decisions(v, "local")
	if e != nil || len(view.Pending) != 2 {
		t.Fatal(e)
	}
	for _, d := range view.Pending {
		if d.Tool == "call" && (d.Title != "Review" || !bytes.Contains(d.Subject, []byte("do task"))) {
			t.Fatal("lost tool details")
		}
		if d.Tool == "missing" && !bytes.Contains(d.Subject, []byte("unverified")) {
			t.Fatal("guessed details")
		}
	}
}
