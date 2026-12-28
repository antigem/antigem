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
	"strings"
	"testing"
	"time"
)

type fixture struct {
	*testing.T
	c        *Conn
	endpoint net.Conn
	in       *bufio.Reader
	ctx      context.Context
}

func setup(t *testing.T, limits Limits) *fixture {
	t.Helper()
	a, b := net.Pipe()
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	deadline, _ := ctx.Deadline()
	b.SetDeadline(deadline)
	c, err := New(Streams{Input: a, Output: a}, limits)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { cancel(); b.Close(); c.Close() })
	return &fixture{t, c, b, bufio.NewReader(b), ctx}
}

func (f *fixture) write(s string) {
	f.Helper()
	if _, err := io.WriteString(f.endpoint, s+"\n"); err != nil {
		f.Fatal(err)
	}
}
func (f *fixture) read() frame {
	f.Helper()
	b, e := f.in.ReadBytes('\n')
	if e != nil {
		f.Fatal(e)
	}
	var m frame
	if json.Unmarshal(b, &m) != nil || m.RPC != "2.0" {
		f.Fatal("bad frame", string(b))
	}
	return m
}
func (f *fixture) start(pref Preference, features ClientFeatures) <-chan error {
	done := make(chan error, 1)
	go func() { _, e := f.c.Initialize(f.ctx, pref, features, "fixture"); done <- e }()
	req := f.read()
	if req.Method != "initialize" || string(req.ID) != `"c1"` {
		f.Fatal("init")
	}
	if pref == Stable != bytes.Contains(req.Params, []byte("clientCapabilities")) {
		f.Fatal("wrong initialization")
	}
	return done
}
func (f *fixture) init(v int) {
	f.Helper()
	pref := Stable
	wire := `{"protocolVersion":1,"agentCapabilities":{"loadSession":true}}`
	if v == 2 {
		pref = PreviewOnly
		wire = `{"protocolVersion":2,"info":{"name":"agent","version":"1"},"capabilities":{"session":{}}}`
	}
	ready := f.start(pref, ClientFeatures{})
	f.write(`{"jsonrpc":"2.0","id":"c1","result":` + wire + `}`)
	if err := <-ready; err != nil {
		f.Fatal(err)
	}
}
func (f *fixture) ask(ctx context.Context, method string) <-chan result {
	done := make(chan result, 1)
	go func() {
		v, err := f.c.Do(ctx, Command{ContractVersion, f.c.Generation(), method, jsontext.Value(`{"sessionId":"s","prompt":[{"type":"text","text":"hello"}]}`)})
		done <- result{v, err}
	}()
	return done
}
func (f *fixture) event(pos Cursor, kind string) Event {
	f.Helper()
	for {
		events, err := f.c.Next(f.ctx, pos, 32)
		if err != nil {
			f.Fatal(err)
		}
		for _, v := range events {
			pos = v.Cursor
			if v.Kind == kind {
				return v
			}
		}
	}
}
func (f *fixture) failCode(code int) {
	f.Helper()
	m := f.read()
	var value Fault
	if json.Unmarshal(m.Error, &value) != nil || value.Code != code {
		f.Fatalf("expected %d got %s", code, m.Error)
	}
}

const approval = `{"jsonrpc":"2.0","id":%s,"method":"session/request_permission","params":{"sessionId":"s","title":"Review π","options":[{"optionId":"no","name":"No","kind":"reject_once"}]}}`
const denied = `{"outcome":{"outcome":"selected","optionId":"no"}}`
const update = `{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s","update":{"sessionUpdate":"agent_message_chunk","messageId":"m","content":{"type":"text","text":"π"}}}}`

func TestDuplex(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	pos := f.c.Snapshot().Cursor
	pending := f.ask(f.ctx, "session/prompt")
	prompt := f.read()
	if string(prompt.ID) != `"c2"` {
		t.Fatal("unexpected id")
	}
	// Incoming ids can overlap a pending client request. Numeric and string
	// ids in the same direction must still identify separate calls.
	s := fmt.Sprintf(approval, `"c2"`) + "\r\n" + update + "\n" + fmt.Sprintf(approval, `1`) + "\n" + fmt.Sprintf(approval, `"1"`) + "\n"
	cut := strings.Index(s, "π") + 1
	for _, part := range []string{s[:cut], s[cut:]} {
		if _, err := io.WriteString(f.endpoint, part); err != nil {
			t.Fatal(err)
		}
	}
	var requests []Event
	for len(requests) < 3 {
		page, err := f.c.Next(f.ctx, pos, 1)
		if err != nil {
			t.Fatal(err)
		}
		e := page[0]
		if e.Seq != pos.Seq+1 {
			t.Fatal("out of order")
		}
		pos = e.Cursor
		if e.Kind == "request" {
			requests = append(requests, e)
		} else if !bytes.Contains(e.Params, []byte("π")) {
			t.Fatal("split bytes")
		}
	}
	snap := f.c.Snapshot()
	if len(snap.Pending) != 3 || snap.Metrics.Pending != 1 {
		t.Fatal("wrong pending count")
	}
	snap.Pending[0].Params[0] = '!'
	if f.c.Snapshot().Pending[0].Params[0] != '{' {
		t.Fatal("aliased snapshot")
	}
	for i, id := range []string{`"c2"`, `1`, `"1"`} {
		e := requests[i]
		if f.c.Reply("old", e.Ticket, jsontext.Value(denied), nil) != ErrStale {
			t.Fatal("stale generation")
		}
		if err := f.c.Reply(e.Generation, e.Ticket, jsontext.Value(denied), nil); err != nil {
			t.Fatal(err)
		}
		if f.c.Reply(e.Generation, e.Ticket, jsontext.Value(denied), nil) != ErrStale {
			t.Fatal("duplicate reply")
		}
		if m := f.read(); string(m.ID) != id || m.Result == nil {
			t.Fatal("mismatched answer")
		}
	}
	f.write(`{"jsonrpc":"2.0","id":"c2","result":{"messageId":"ok"}}`)
	if r := <-pending; r.err != nil || !bytes.Contains(r.value, []byte("ok")) {
		t.Fatal(r.err)
	}
	// Duplicate and stale completions can't settle the next call.
	f.write(`{"jsonrpc":"2.0","id":"c2","result":{}}`)
	other := f.ask(f.ctx, "session/list")
	_ = f.read()
	f.write(`{"jsonrpc":"2.0","id":"c3","error":{"code":-32000,"message":"private"}}`)
	var fault *Fault
	r := <-other
	if !errors.As(r.err, &fault) || fault.Code != -32000 || strings.Contains(r.err.Error(), "private") || f.c.Snapshot().Metrics.Ignored != 1 {
		t.Fatal(r.err)
	}
}

func TestNegotiation(t *testing.T) {
	for _, tc := range []struct {
		pref    Preference
		version int
		want    error
	}{
		{Stable, 1, nil}, {PreferPreview, 1, nil}, {Stable, 2, ErrVersion}, {PreviewOnly, 1, ErrVersion}, {PreferPreview, 3, ErrVersion},
	} {
		f := setup(t, DefaultLimits())
		f.write(`{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{}}`)
		f.failCode(-32600)
		f.write(update)
		ready := f.start(tc.pref, ClientFeatures{FilesRead: true})
		f.write(fmt.Sprintf(`{"jsonrpc":"2.0","id":"c1","result":{"protocolVersion":%d}}`, tc.version))
		if err := <-ready; err != tc.want {
			t.Fatalf("%+v got %v", tc, err)
		}
		if tc.want != nil {
			continue
		}
		if _, err := f.c.Initialize(f.ctx, Stable, ClientFeatures{}, "test"); err != ErrDenied {
			t.Fatal("reinitialized")
		}
		if tc.pref == PreferPreview {
			f.write(`{"jsonrpc":"2.0","id":"fs","method":"fs/read_text_file","params":{}}`)
			f.failCode(-32601)
		}
	}
	if _, err := decodeHello(PreviewOnly, encode(map[string]int{"protocolVersion": 2})); err != ErrProtocol {
		t.Fatal("missing info")
	}
	if _, err := decodeHello(Stable, encode(map[string]any{"protocolVersion": 1, "agentCapabilities": []string{"a"}})); err != ErrProtocol {
		t.Fatal("invalid capabilities")
	}
}

func TestFaults(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	for _, s := range []string{"garbage", "", `{"x":1,"x":1}`, "{}{}", "{\"text\":\"\xff\"}", strings.Repeat("[", 65) + strings.Repeat("]", 65)} {
		f.write(s)
		f.failCode(-32700)
	}
	for _, s := range []string{"[]", `{"jsonrpc":"2.0","method":"test","id":null}`, `{"jsonrpc":"2.0","id":9007199254740992,"method":"test"}`, `{"jsonrpc":"2.0","id":true,"method":"test"}`} {
		f.write(s)
		f.failCode(-32600)
	}
	f.write(`{"jsonrpc":"2.0","id":1,"method":"_unknown"}`)
	f.failCode(-32601)
	f.write(`{"jsonrpc":"2.0","method":"_unknown"}`)
	f.write(`{"jsonrpc":"2.0","id":3,"method":"session/request_permission","params":[]}`)
	f.failCode(-32602)
	pos := f.c.Snapshot().Cursor
	f.write(update)
	if f.event(pos, "notification").Seq != pos.Seq+1 {
		t.Fatal("bad event")
	}
	if _, err := f.c.Do(f.ctx, Command{1, "old", "session/new", jsontext.Value("{}")}); err != ErrStale {
		t.Fatal(err)
	}
	if _, err := f.c.Do(f.ctx, Command{1, f.c.Generation(), "session/load", jsontext.Value("{}")}); err != ErrDenied {
		t.Fatal(err)
	}
}

func TestCapabilities(t *testing.T) {
	for _, tc := range []struct {
		v            int
		caps, method string
		want         bool
	}{
		{1, `{"loadSession":{}}`, "session/load", false},
		{1, `{"loadSession":true}`, "session/load", true},
		{1, `{"sessionCapabilities":{"title":true}}`, "session/set_title", false},
		{1, `{"sessionCapabilities":{"title":{}}}`, "session/set_title", true},
		{1, `{}`, "session/list", false},
		{2, `{}`, "session/new", false},
		{2, `{"session":{}}`, "session/list", true},
		{2, `{"session":{"delete":false}}`, "session/delete", false},
		{2, `{"session":{"delete":{}}}`, "session/delete", true},
		{2, `{"session":{}}`, "auth/login", false},
	} {
		if (Peer{Version: tc.v, Capabilities: jsontext.Value(tc.caps)}).permits(tc.method) != tc.want {
			t.Error(tc)
		}
	}
}

func TestMalformedResponseAndOversizedInput(t *testing.T) {
	limits := DefaultLimits()
	limits.Frame = 512
	f := setup(t, limits)
	f.init(2)
	wait := f.ask(f.ctx, "session/prompt")
	f.read()
	f.write(`{"jsonrpc":"2.0","id":"c2","result":{},"error":{}}`)
	r := <-wait
	var lost *Unconfirmed
	if !errors.As(r.err, &lost) || !errors.Is(r.err, ErrProtocol) {
		t.Fatal(r.err)
	}
	other := setup(t, limits)
	other.init(2)
	// The stream is deliberately cut off without a newline.
	other.endpoint.Write(bytes.Repeat([]byte{'x'}, 1024))
	select {
	case <-other.c.Done():
		if other.c.Err() != ErrCapacity {
			t.Fatal(other.c.Err())
		}
	case <-other.ctx.Done():
		t.Fatal("did not stop")
	}
}
