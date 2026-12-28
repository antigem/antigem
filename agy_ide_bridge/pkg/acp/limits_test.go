package acp

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json/jsontext"
	"errors"
	"fmt"
	"io"
	"net"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestCancellationAndLateAnswers(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	ctx, cancel := context.WithCancel(f.ctx)
	response := f.ask(ctx, "session/prompt")
	f.read()
	cancel()
	var lost *Unconfirmed
	if r := <-response; !errors.As(r.err, &lost) || !errors.Is(r.err, context.Canceled) {
		t.Fatal(r.err)
	}
	if m := f.read(); m.Method != "$/cancel_request" || string(m.Params) != `{"requestId":"c2"}` {
		t.Fatal(m)
	}
	f.write(`{"jsonrpc":"2.0","id":"c2","result":{"messageId":"late"}}`)
	pos := f.c.Snapshot().Cursor
	f.write(fmt.Sprintf(approval, `"again"`))
	e := f.event(pos, "request")
	f.write(`{"jsonrpc":"2.0","method":"$/cancel_request","params":{"requestId":"again"}}`)
	if r := f.read(); string(r.ID) != `"again"` || !bytes.Contains(r.Result, []byte("cancelled")) {
		t.Fatal(r)
	}
	f.write(fmt.Sprintf(approval, `"again"`))
	next := f.event(e.Cursor, "request")
	if next.Ticket == e.Ticket || f.c.Reply(e.Generation, e.Ticket, jsontext.Value(denied), nil) != ErrStale {
		t.Fatal("stale decision")
	}
	if err := f.c.Reply(next.Generation, next.Ticket, nil, &Fault{Code: -32602, Message: "Invalid params"}); err != nil {
		t.Fatal(err)
	}
	f.failCode(-32602)
	if f.c.Snapshot().Metrics.Callbacks != 0 {
		t.Fatal("pending decisions")
	}
}

func TestConcurrentDecision(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	p := f.c.Snapshot().Cursor
	f.write(fmt.Sprintf(approval, `1`))
	event := f.event(p, "request")
	var wg sync.WaitGroup
	errs := make(chan error, 20)
	for range 20 {
		wg.Go(func() { errs <- f.c.Reply(event.Generation, event.Ticket, jsontext.Value(denied), nil) })
	}
	wg.Wait()
	close(errs)
	var success int
	for err := range errs {
		if err == nil {
			success++
		} else if err != ErrStale {
			t.Fatal(err)
		}
	}
	if success != 1 {
		t.Fatal(success)
	}
	if r := f.read(); string(r.ID) != "1" {
		t.Fatal("not resolved")
	}
}

func TestExpiryAndWaiterTimeout(t *testing.T) {
	limits := DefaultLimits()
	limits.Decision = 30 * time.Millisecond
	f := setup(t, limits)
	f.init(2)
	p := f.c.Snapshot().Cursor
	ctx, cancel := context.WithCancel(f.ctx)
	cancel()
	if _, err := f.c.Next(ctx, p, 1); !errors.Is(err, context.Canceled) {
		t.Fatal("wait leaked")
	}
	f.write(fmt.Sprintf(approval, "2"))
	if !bytes.Contains(f.read().Result, []byte("cancelled")) {
		t.Fatal("no automatic rejection")
	}
	if f.event(p, "cancelled").Ticket == "" {
		t.Fatal("ticket missing")
	}
}

func TestRetainedBoundAndSnapshot(t *testing.T) {
	limit := DefaultLimits()
	limit.Frame = 1024
	limit.History = 2048
	limit.Events = 4
	limit.InFlight = 1
	f := setup(t, limit)
	f.init(2)
	p := f.c.Snapshot().Cursor
	f.write(fmt.Sprintf(approval, `1`))
	f.write(fmt.Sprintf(approval, `2`))
	f.failCode(-32603)
	for range 60 {
		f.write(update)
	}
	f.write(`{"jsonrpc":"2.0","id":3,"method":"_unsupported"}`)
	f.failCode(-32601) // ordered barrier
	snap := f.c.Snapshot()
	if snap.Metrics.Dropped == 0 || snap.Metrics.RetainedBytes > limit.History || len(snap.Pending) != 1 {
		t.Fatal(snap)
	}
	if _, err := f.c.Next(f.ctx, p, 3); err != ErrGap {
		t.Fatal("hidden loss", err)
	}
	if _, err := f.c.Next(f.ctx, Cursor{}, 3); err != ErrStale {
		t.Fatal(err)
	}
	if _, err := f.c.Next(f.ctx, snap.Cursor, 0); err != ErrCapacity {
		t.Fatal(err)
	}
	first := f.ask(f.ctx, "session/prompt")
	f.read()
	if e := (<-f.ask(f.ctx, "session/prompt")).err; e != ErrCapacity {
		t.Fatal(e)
	}
	f.endpoint.Close()
	var lost *Unconfirmed
	if r := <-first; !errors.As(r.err, &lost) {
		t.Fatal("missing unknown outcome", r.err)
	}
	if len(f.c.Snapshot().Pending) != 0 {
		t.Fatal("authority survived disconnect")
	}
}

func TestBlockedWriteAndShortWrite(t *testing.T) {
	limits := DefaultLimits()
	limits.Write = 45 * time.Millisecond
	f := setup(t, limits)
	if _, err := f.c.Initialize(f.ctx, Stable, ClientFeatures{}, "test"); !errors.Is(err, ErrWrite) {
		t.Fatal(err)
	}
	in, out := net.Pipe()
	defer out.Close()
	c, err := New(Streams{Input: brokenWriter{in}, Output: in}, DefaultLimits())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	if _, err := c.Initialize(f.ctx, Stable, ClientFeatures{}, "test"); !errors.Is(err, ErrWrite) {
		t.Fatal(err)
	}
}

type brokenWriter struct{ io.WriteCloser }

func (b brokenWriter) Write(data []byte) (int, error) { return len(data) - 1, nil }

func TestFramingAndDiagnosticPrivacy(t *testing.T) {
	for _, tc := range []struct {
		input string
		want  error
	}{
		{"a", ErrFraming}, {strings.Repeat("b", 100) + "\n", ErrCapacity}, {"", io.EOF},
	} {
		if _, err := readFrame(bufio.NewReaderSize(strings.NewReader(tc.input), 16), 64); !errors.Is(err, tc.want) {
			t.Fatal(err)
		}
	}
	if line, err := readFrame(bufio.NewReaderSize(strings.NewReader(strings.Repeat("z", 64)+"\n"), 16), 64); err != nil || len(line) != 64 {
		t.Fatal("exact boundary", err)
	}
	in, out := net.Pipe()
	defer out.Close()
	stream := strings.Repeat("do-not-log", 4096)
	d := io.NopCloser(strings.NewReader(stream))
	c, err := New(Streams{Input: in, Output: in, Diagnostics: d}, DefaultLimits())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	deadline := time.Now().Add(time.Second)
	for c.Snapshot().Metrics.DiagnosticBytes < uint64(len(stream)) && time.Now().Before(deadline) {
		time.Sleep(time.Millisecond)
	}
	s := c.Snapshot()
	if s.Metrics.DiagnosticBytes != uint64(len(stream)) || strings.Contains(fmt.Sprint(s), "do-not-log") {
		t.Fatal("diagnostics")
	}
}

func FuzzFrames(f *testing.F) {
	for _, seed := range []string{update, `{"jsonrpc":"2.0","id":null}`, `["x"]`, `{"a":1,"a":2}`} {
		f.Add(seed)
	}
	f.Fuzz(func(t *testing.T, raw string) {
		if len(raw) > 8192 {
			return
		}
		wire := bufio.NewReaderSize(strings.NewReader(raw+"\n"), 32)
		line, err := readFrame(wire, 4096)
		if err == nil && len(line) > 4096 {
			t.Fatal("unbounded")
		}
		if validJSON(line) && !jsontext.Value(line).IsValid() {
			t.Fatal("invalid value")
		}
	})
}
