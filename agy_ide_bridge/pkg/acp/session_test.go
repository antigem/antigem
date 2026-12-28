package acp

import (
	"context"
	"encoding/json/v2"
	"errors"
	"fmt"
	"testing"
	"time"
)

func TestTurnAndApproval(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		t.Run(fmt.Sprint(pref), func(t *testing.T) { testTurn(t, pref) })
	}
}
func testTurn(t *testing.T, pref Preference) {
	l := host(t)
	l.spec.Preference = pref
	ctx, cancel := context.WithTimeout(t.Context(), 15*time.Second)
	defer cancel()
	v := l.start()
	session, e := l.m.createSession(ctx, v, l.a)
	if e != nil || session != "local-example" {
		t.Fatal(e)
	}
	actor := l.a.Actor
	cursor := Cursor{Generation: v.Generation}
	for i, decision := range []string{"allow_once", "reject_once", "cancel", "immediate", "allow_once"} {
		nonce := fmt.Sprintf("nonce-%d", i)
		if e = l.m.submit(v, actor, nonce, "synthetic"); e != nil {
			t.Fatal(e)
		}
		if decision == "immediate" {
			if e = l.m.cancelTurn(v, actor, nonce); e != nil {
				t.Fatal(e)
			}
		}
		messages, approvals, terminal := 0, 0, ""
		for terminal == "" {
			events, e := l.m.Events(ctx, v, actor, cursor)
			if e != nil {
				t.Fatal(e)
			}
			for _, item := range events {
				cursor = item.Cursor
				switch item.Kind {
				case "request":
					if decision == "immediate" {
						continue
					}
					approvals++
					if err := l.m.decide(v, "foreign", item.Ticket, decision); !errors.Is(err, ErrStale) {
						t.Fatal(err)
					}
					if err := l.m.decide(v, actor, item.Ticket, "allow_always"); err != ErrDenied {
						t.Fatal(err)
					}
					if decision == "cancel" {
						if e = l.m.cancelTurn(v, actor, nonce); e != nil {
							t.Fatal(e)
						}
					} else {
						if e = l.m.decide(v, actor, item.Ticket, decision); e != nil {
							t.Fatal(e)
						}
						if err := l.m.decide(v, actor, item.Ticket, decision); err == nil {
							t.Fatal("duplicate decision")
						}
					}
				case "notification":
					var data struct {
						Update struct {
							Type string `json:"sessionUpdate"`
						} `json:"update"`
					}
					if err := json.Unmarshal(item.Params, &data); err != nil {
						t.Fatal(err)
					}
					if data.Update.Type == "agent_message_chunk" {
						messages++
					}
				case "turn_end":
					var data map[string]string
					if err := json.Unmarshal(item.Params, &data); err != nil || data["nonce"] != nonce {
						t.Fatal("wrong outcome")
					}
					terminal = data["stopReason"]
				}
			}
		}
		if decision == "cancel" || decision == "immediate" {
			if terminal != "cancelled" || messages != 0 {
				t.Fatal(terminal, messages)
			}
		} else if messages != 2 || terminal != "end_turn" || approvals != 1 {
			t.Fatal(messages, terminal, approvals)
		}
		if got, e := l.m.receipt(v, actor, nonce); e != nil || got != terminal {
			t.Fatal("receipt", got, e)
		}
		if err := l.m.submit(v, actor, nonce, "changed"); err != ErrConflict {
			t.Fatal("nonce accepted twice")
		}
		snap, e := l.m.Snapshot(v, actor)
		if e != nil || len(snap.Pending) > 0 {
			t.Fatal("orphaned prompt", e)
		}
	}
}
