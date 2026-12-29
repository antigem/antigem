//go:build acpstress

package acp

import (
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"runtime"
	"strings"
	"testing"
	"time"
	"unicode/utf8"

	"gemini-server/pkg/acp/internal/contract"
)

// The decoder and pager are production code. There is no fake history
// service that can return the expected cursor on their behalf.
func TestBoundedMixedHistory(t *testing.T) {
	for _, dialect := range []int{1, 2} {
		t.Run(fmt.Sprintf("v%d", dialect), func(t *testing.T) {
			limits := DefaultLimits()
			c := &Conn{generation: "test", limits: limits, peer: Peer{Version: dialect}}
			c.log.signal = make(chan struct{})
			c.log.retain = true
			initial := Cursor{Generation: c.generation}
			cursor := initial
			wire := []byte(update)
			start := time.Now()
			maxBytes := 0
			for i := 1; i <= 1000000; i++ {
				if i <= 100000 {
					if err := c.receive(wire); err != nil {
						t.Fatal(i, err)
					}
				} else {
					c.emit(Event{Kind: "notification", Method: "session/update", Params: jsontext.Value(`{"sessionId":"s","update":{"sessionUpdate":"_opaque","value":9007199254740993}}`)})
				}
				if i%128 != 0 && i != 1000000 {
					continue
				}
				page, err := c.Next(t.Context(), cursor, 128)
				if err != nil || len(page) != i-int(cursor.Seq) {
					t.Fatalf("gap at %d: %v len %d", i, err, len(page))
				}
				for _, row := range page {
					if row.Seq != cursor.Seq+1 || row.Generation != cursor.Generation || row.Kind != "notification" {
						t.Fatal("incorrect order", i)
					}
					if row.Seq > 100000 && !bytes.Contains(row.Params, []byte("9007199254740993")) {
						t.Fatal("opaque value changed")
					}
					cursor = row.Cursor
				}
				if i == 100096 || i == 500096 || i == 1000000 {
					runtime.GC()
					var memory runtime.MemStats
					runtime.ReadMemStats(&memory)
					t.Logf("rows=%d test process heap after collection=%d", i, memory.HeapAlloc)
				}
				snap := c.Snapshot()
				maxBytes = max(maxBytes, snap.Metrics.RetainedBytes)
				if len(c.log.events) > limits.Events || len(c.log.recovery) > 4096 || maxBytes > limits.History+(2<<20) || snap.Metrics.Callbacks != 0 {
					t.Fatal("unbounded retention or hidden callback")
				}
			}
			if _, err := c.Next(t.Context(), initial, 1); !errors.Is(err, ErrGap) {
				t.Fatal("overrun hidden", err)
			}
			if _, err := c.recoverPage(initial); !errors.Is(err, ErrGap) {
				t.Fatal("expired history was resurrected", err)
			}
			cursor.Seq -= 1024
			for cursor.Seq < 1000000 {
				page, e := c.recoverPage(cursor)
				if e != nil || len(page) == 0 || len(page) > 64 {
					t.Fatal("recovery page", e)
				}
				for _, item := range page {
					if item.Seq != cursor.Seq+1 {
						t.Fatal("recovery order")
					}
					cursor = item.Cursor
				}
			}
			if c.Snapshot().Metrics.Received != 100000 {
				t.Fatal("decode count")
			}
			t.Logf("100000 decoded, 1000000 paged, retained accounting high water %d bytes, elapsed %s", maxBytes, time.Since(start))
		})
	}
}

// One durable parent. Queue 100 synthetic tasks and launch only the next
// pair once both preceding reports are explicitly acknowledged and reaped.
func TestHundredWorkerReturns(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "qualified", PreviewOnly, false)
	var queue []string
	for i := 0; i < 100; i++ {
		queue = append(queue, fmt.Sprintf("worker-%03d", i))
	}
	seen := map[string]bool{}
	for len(queue) > 0 {
		batch := localRequest{Viewer: parent, Nonce: "batch-" + queue[0]}
		var running []localRequest
		for i, name := range queue[:2] {
			worker := workSession(t, l, name, Preference(1+i), false)
			running = append(running, startAssignment(t, l, parent, worker, "public task"))
		}
		for i, q := range running {
			r := runAssignment(t, l, "wait", q).(AssignmentReport)
			if r.Stage != "ready" || r.Outcome != "end_turn" || r.Text != "Public answer by "+queue[i] || seen[r.ID] || r.Uncertain || r.Partial {
				t.Fatal("missing, duplicate or misattributed result", queue[i])
			}
			seen[r.ID] = true
			batch.Assignment.IDs = append(batch.Assignment.IDs, r.ID)
		}
		first := runAssignment(t, l, "claim", batch).(ReportDelivery)
		replay := runAssignment(t, l, "claim", batch).(ReportDelivery)
		if len(first.Reports) != 2 || first.Receipt == "" || first.Receipt != replay.Receipt || replay.Continuation {
			t.Fatal("duplicate continuation")
		}
		batch.Assignment.Receipt = first.Receipt
		runAssignment(t, l, "ack", batch)
		for _, q := range running {
			if runAssignment(t, l, "get", q).(AssignmentReport).Stage != "delivered" {
				t.Fatal("receipt lost")
			}
			if err := l.m.Stop(t.Context(), q.Assignment.Worker.Binding, l.a.Actor); err != nil {
				t.Fatal("close worker", err)
			}
		}
		queue = queue[2:]
	}
	r, e := l.m.accountOwner(parent, l.a.Actor)
	if e != nil || r.contextSent || len(seen) != 100 {
		t.Fatal("parent changed or work lost")
	}
	t.Log("100 distinct assignments, 50 recovered group receipts, 0 parent submissions")
}

func TestSlowReaderUnderTerminalFlood(t *testing.T) {
	// The consumer only samples a small tail at 10 ms intervals, even though UTF-8
	// characters straddle writes. The producer must not wait for it.
	tail := terminalTail{buf: make([]byte, 128<<10)}
	packet := bytes.Repeat([]byte("abcdef💡"), 3277)
	done := make(chan struct{})
	go func() {
		defer close(done)
		for range 2048 {
			tail.Write(packet[:len(packet)-2])
			tail.Write(packet[len(packet)-2:])
		}
		tail.Write([]byte("complete"))
		tail.finish()
	}()
	ticker := time.NewTicker(10 * time.Millisecond)
	defer ticker.Stop()
	deadline := time.After(30 * time.Second)
	reads := 0
	for {
		select {
		case <-deadline:
			t.Fatal("producer stalled")
		case <-ticker.C:
			got, _ := tail.tail(4096)
			if len(got) > 4096 || !utf8.ValidString(got) {
				t.Fatal("invalid partial output")
			}
			reads++
		case <-done:
			got, truncated := tail.tail(128 << 10)
			if !truncated || len(got) > 128<<10 || !strings.HasSuffix(got, "complete") || !utf8.ValidString(got) {
				t.Fatal("invalid final tail")
			}
			t.Logf("wrote %d bytes, retained %d, %d delayed reads", 2048*len(packet)+8, len(got), reads)
			return
		}
	}
}

// Cross-check the production dispatch vocabulary against the checked-in
// method maps and the actual envelope definitions, not a second hand list.
// These checks cover direction and stale generation only.
func TestBaselineMethodFence(t *testing.T) {
	for _, v := range []int{1, 2} {
		root := fmt.Sprintf("../../../scripts/acp/spec/v%d/", v)
		load := func(name string, dst any) {
			t.Helper()
			raw, err := os.ReadFile(root + name + ".json")
			if err != nil {
				t.Fatal(err)
			}
			if err = json.Unmarshal(raw, dst); err != nil {
				t.Fatal(err)
			}
		}
		var meta map[string]jsontext.Value
		load("meta", &meta)
		var schema struct {
			Defs map[string]struct {
				Method string `json:"x-method"`
				Side   string `json:"x-side"`
			} `json:"$defs"`
		}
		load("schema", &schema)
		f := setup(t, DefaultLimits())
		f.init(v)
		prefix := f.c.Snapshot()
		seen := map[string]bool{}
		for side, receiver := range map[string]contract.Receiver{"agent": contract.Agent, "client": contract.Client, "protocol": contract.Protocol} {
			var methods map[string]string
			if e := json.Unmarshal(meta[side+"Methods"], &methods); e != nil {
				t.Fatal(e)
			}
			for _, name := range methods {
				t.Run(fmt.Sprintf("v%d/%s/%s", v, side, name), func(t *testing.T) {
					if seen[name] {
						t.Fatal("method collision")
					}
					seen[name] = true
					notifications, requests, responses := 0, 0, 0
					for definition, envelope := range schema.Defs {
						if envelope.Method != name || envelope.Side != side {
							continue
						}
						switch {
						case strings.HasSuffix(definition, "Notification"):
							notifications++
						case strings.HasSuffix(definition, "Request"):
							requests++
						case strings.HasSuffix(definition, "Response"):
							responses++
						default:
							t.Fatal(definition)
						}
					}
					if !(notifications == 1 && requests+responses == 0 || notifications == 0 && requests == 1 && responses == 1) {
						t.Fatal("unexpected envelope")
					}
					item, ok := contract.Lookup(v, name)
					if !ok || item.Receiver != receiver || item.Notification != (notifications == 1) {
						t.Fatal("inconsistent production table", item)
					}
					cmd := Command{ContractVersion, "previous", name, jsontext.Value(`{"sessionId":"s"}`)}
					if _, e := f.c.Do(t.Context(), cmd); !errors.Is(e, ErrStale) {
						t.Fatal("wrong owner", e)
					}
					if receiver != contract.Agent || name == "initialize" {
						cmd.Generation = f.c.Generation()
						if _, e := f.c.Do(t.Context(), cmd); !errors.Is(e, ErrDenied) {
							t.Fatal("wrong direction", e)
						}
					}
				})
			}
		}
		after := f.c.Snapshot()
		if after.Cursor != prefix.Cursor || after.Metrics.Sent != prefix.Metrics.Sent || after.Metrics.Pending != 0 || after.Metrics.Callbacks != 0 {
			t.Fatal("unexpected dispatch")
		}
	}
}

func TestHundredReattachmentsDuringApproval(t *testing.T) {
	for _, dialect := range []Preference{Stable, PreviewOnly} {
		t.Run(fmt.Sprintf("v%d", dialect), func(t *testing.T) {
			l := host(t)
			v := workSession(t, l, "waiting", dialect, false)
			original := v.Binding
			if e := l.m.submit(v, l.a.Actor, "first", "ask"); e != nil {
				t.Fatal(e)
			}
			end := time.Now().Add(10 * time.Second)
			var ticket Decision
			for ticket.Ticket == "" {
				inbox, e := l.m.decisions(v, l.a.Actor)
				if e != nil || time.Now().After(end) {
					t.Fatal("decision never arrived", e)
				}
				if len(inbox.Pending) > 0 {
					ticket = inbox.Pending[0]
				} else {
					time.Sleep(time.Millisecond)
				}
			}
			reply := DecisionReply{Proof: ticket.Proof, Action: "select", Option: "ok"}
			for i := range 100 {
				old := v
				if e := l.m.Detach(old, l.a.Actor); e != nil {
					t.Fatal(i, e)
				}
				if _, e := l.m.Attach(original, "another user"); e == nil {
					t.Fatal("unrelated actor")
				}
				next, e := l.m.Attach(original, l.a.Actor)
				if e != nil || next.Lease == old.Lease || next.Binding != original {
					t.Fatal("changed session", i, e)
				}
				if _, e := l.m.resolveDecision(old, l.a.Actor, ticket.Ticket, reply); !errors.Is(e, ErrStale) {
					t.Fatal("old lease was accepted", e)
				}
				v = next
				inbox, e := l.m.decisions(v, l.a.Actor)
				if e != nil || len(inbox.Pending) != 1 || inbox.Pending[0].Ticket != ticket.Ticket {
					t.Fatal("decision lost or duplicated", i, e)
				}
			}
			if _, e := l.m.resolveDecision(v, l.a.Actor, ticket.Ticket, reply); e != nil {
				t.Fatal("current answer", e)
			}
			for {
				state, e := l.m.receipt(v, l.a.Actor, "first")
				if state == "end_turn" {
					break
				}
				if e != nil || time.Now().After(end) {
					t.Fatal("receipt lost", state, e)
				}
				time.Sleep(time.Millisecond)
			}
			if e := l.m.submit(v, l.a.Actor, "first", "ask"); !errors.Is(e, ErrConflict) {
				t.Fatal("reused receipt", e)
			}
			if state, e := l.m.Snapshot(v, l.a.Actor); e != nil || len(state.Pending) > 0 {
				t.Fatal("stale decision", e)
			}
		})
	}
}
