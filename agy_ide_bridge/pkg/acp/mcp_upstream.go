package acp

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"strings"
	"sync"
	"time"
)

// Serialize one upstream call per service. Multiple service grants do not
// share a transport, session, cookie jar, environment or pending request.
type mcpUpstream interface {
	Request(context.Context, string, jsontext.Value) (jsontext.Value, error)
	Close()
}
type mcpExchange struct {
	queue  chan struct{}
	reset  context.CancelFunc
	ctx    context.Context
	finish sync.Once
	close  func()
	send   func(context.Context, frame) (func() (jsontext.Value, error), error)
}

func (x *mcpExchange) Close() {
	x.finish.Do(func() {
		x.reset()
		if x.close != nil {
			x.close()
		}
	})
}
func (x *mcpExchange) Request(ctx context.Context, method string, params jsontext.Value) (jsontext.Value, error) {
	select {
	case x.queue <- struct{}{}:
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-x.ctx.Done():
		return nil, ErrMCP
	}
	defer func() { <-x.queue }()
	if ctx.Err() != nil || x.ctx.Err() != nil {
		return nil, ErrMCP
	}
	out := frame{RPC: "2.0", Method: method, Params: params}
	if !strings.HasPrefix(method, "notifications/") {
		out.ID = encode(rand.Text())
	}
	// Do not leave an abandoned pipe reader to steal the next reply.
	interrupt := context.AfterFunc(ctx, x.Close)
	defer interrupt()
	next, e := x.send(ctx, out)
	if e != nil {
		return nil, e
	}
	if out.ID == nil {
		return nil, nil
	}
	if next == nil {
		return nil, ErrMCP
	}
	for range 128 {
		raw, e := next()
		if e != nil {
			return nil, e
		}
		var in frame
		if len(raw) > mcpMaxMessage || !validJSON(raw) || json.Unmarshal(raw, &in) != nil || in.RPC != "2.0" {
			return nil, ErrMCP
		}
		if in.Method != "" && in.ID == nil {
			continue
		}
		// There is no client sampling, request forwarding, external roots
		// or server-initiated escalation on a tools-only connection.
		if in.Method != "" || !bytes.Equal(out.ID, in.ID) || in.Error != nil || in.Result.Kind() != '{' {
			return nil, ErrMCP
		}
		return in.Result, nil
	}
	return nil, ErrCapacity
}

func (g *mcpGrant) connect(ctx context.Context) (mcpUpstream, error) {
	owner, cancel := context.WithCancel(g.ctx)
	x := &mcpExchange{ctx: owner, reset: cancel, queue: make(chan struct{}, 1)}
	var e error
	if g.spec.local != nil {
		e = g.connectProcess(x, ctx)
	} else {
		e = g.connectURL(x, ctx)
	}
	if e != nil || ctx.Err() != nil || owner.Err() != nil {
		x.Close()
		return nil, ErrMCP
	}
	return x, nil
}
func (g *mcpGrant) connectProcess(x *mcpExchange, ctx context.Context) error {
	p := g.spec.local
	cmd := exec.Command(p.spec.Program, p.spec.Args...)
	cmd.Dir = p.spec.Workspace
	cmd.Env = []string{}
	for _, name := range p.review.EnvNames {
		cmd.Env = append(cmd.Env, name+"="+p.spec.Env[name])
	}
	in, w, e := os.Pipe()
	if e != nil {
		return e
	}
	defer in.Close()
	r, out, e := os.Pipe()
	if e != nil {
		w.Close()
		return e
	}
	defer out.Close()
	cmd.Stdin, cmd.Stdout = in, out
	tree, e := configureTree(cmd)
	if e != nil {
		w.Close()
		r.Close()
		return e
	}
	if e = p.startChecked(ctx, cmd, func() bool { return g.current(false) }); e != nil {
		tree.close()
		r.Close()
		w.Close()
		return e
	}
	if e = tree.attach(cmd); e != nil {
		tree.close()
		r.Close()
		w.Close()
		_ = cmd.Process.Kill()
		_ = cmd.Wait()
		return e
	}
	reader := bufio.NewReader(r)
	x.send = func(ctx context.Context, msg frame) (func() (jsontext.Value, error), error) {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		packet := append(encode(msg), '\n')
		if _, e := w.Write(packet); e != nil {
			return nil, e
		}
		return func() (jsontext.Value, error) { return readFrame(reader, mcpMaxMessage) }, nil
	}
	done := make(chan struct{})
	var stop sync.Once
	closePipes := func() { stop.Do(func() { w.Close(); r.Close() }) }
	x.close = func() {
		closePipes()
		select {
		case <-done:
		case <-time.After(3 * time.Second):
		}
	}
	go func() {
		exited := make(chan struct{})
		go func() { _ = cmd.Wait(); close(exited) }()
		select {
		case <-x.ctx.Done():
			_ = tree.kill()
		case <-exited:
		}
		_ = tree.close()
		select {
		case <-exited:
		case <-time.After(2 * time.Second):
		}
		closePipes()
		close(done)
	}()
	return nil
}

type sseReader struct {
	r *bufio.Reader
}

func (s sseReader) next() (string, []byte, error) {
	event := "message"
	var data []byte
	for range 4096 {
		line, e := readFrame(s.r, mcpMaxMessage)
		if e != nil {
			return "", nil, e
		}
		if len(line) == 0 {
			if len(data) > 0 {
				return event, bytes.TrimSuffix(data, []byte{'\n'}), nil
			}
			event = "message"
			continue
		}
		k, v, ok := bytes.Cut(line, []byte(":"))
		if !ok {
			continue
		}
		v = bytes.TrimPrefix(v, []byte(" "))
		switch string(k) {
		case "event":
			event = string(v)
		case "data":
			if len(data)+len(v)+1 > mcpMaxMessage {
				return "", nil, ErrCapacity
			}
			data = append(data, v...)
			data = append(data, '\n')
		}
	}
	return "", nil, ErrCapacity
}
func (s sseReader) message() (jsontext.Value, error) {
	for range 128 {
		event, data, e := s.next()
		if e != nil {
			return nil, e
		}
		if event == "message" && len(data) > 0 {
			return data, nil
		}
	}
	return nil, ErrCapacity
}

func (g *mcpGrant) connectURL(x *mcpExchange, ctx context.Context) error {
	spec := g.spec
	target, e := mcpURL(spec.public.Endpoint)
	if e != nil || spec.ip == "" {
		return ErrMCP
	}
	client := mcpClient()
	tr := client.Transport.(*http.Transport)
	tr.DisableCompression = true
	tr.DialContext = func(ctx context.Context, network, address string) (net.Conn, error) {
		d := net.Dialer{Timeout: 6 * time.Second}
		return d.DialContext(ctx, "tcp", spec.ip)
	}
	setup := func(req *http.Request) {
		for k, v := range spec.def.Headers {
			req.Header.Set(k, v)
		}
	}
	var sse *sseReader
	var stream io.ReadCloser
	var active io.ReadCloser
	var mu sync.Mutex
	x.close = func() {
		mu.Lock()
		defer mu.Unlock()
		if stream != nil {
			stream.Close()
		}
		if active != nil {
			active.Close()
		}
		client.CloseIdleConnections()
	}
	if spec.public.Transport == "sse" {
		request, e := http.NewRequestWithContext(x.ctx, "GET", target.String(), nil)
		if e != nil {
			return e
		}
		setup(request)
		request.Header.Set("Accept", "text/event-stream")
		interrupt := context.AfterFunc(ctx, x.reset)
		defer interrupt()
		reply, e := client.Do(request)
		if e != nil {
			return e
		}
		stream = reply.Body
		if reply.StatusCode != 200 || !strings.HasPrefix(reply.Header.Get("Content-Type"), "text/event-stream") {
			return ErrMCP
		}
		sse = &sseReader{bufio.NewReader(stream)}
		event, ep, e := sse.next()
		if e != nil || event != "endpoint" || len(ep) > 4096 {
			return ErrMCP
		}
		dest, e := target.Parse(string(ep))
		if e != nil || dest.Scheme != target.Scheme || dest.Host != target.Host || dest.User != nil || dest.Fragment != "" || mcpRecursive(dest.String()) {
			return ErrMCP
		}
		target = dest
	}
	var sid string
	version := mcpVersion
	x.send = func(ctx context.Context, msg frame) (func() (jsontext.Value, error), error) {
		mu.Lock()
		if active != nil {
			active.Close()
			active = nil
		}
		mu.Unlock()
		request, e := http.NewRequestWithContext(ctx, http.MethodPost, target.String(), bytes.NewReader(encode(msg)))
		if e != nil {
			return nil, e
		}
		setup(request)
		request.Header.Set("Content-Type", "application/json")
		request.Header.Set("Accept", "application/json, text/event-stream")
		if msg.Method != "initialize" {
			if sid != "" {
				request.Header.Set("MCP-Session-Id", sid)
			}
			request.Header.Set("MCP-Protocol-Version", version)
		}
		result, e := client.Do(request)
		if e != nil {
			return nil, e
		}
		mu.Lock()
		active = result.Body
		mu.Unlock()
		if result.StatusCode == 401 || result.StatusCode == 403 {
			result.Body.Close()
			return nil, errMCPCredential
		}
		if result.StatusCode/100 != 2 {
			result.Body.Close()
			return nil, ErrMCP
		}
		if msg.Method == "initialize" {
			sid = result.Header.Get("MCP-Session-Id")
			if !authText(sid, 256) {
				result.Body.Close()
				return nil, ErrMCP
			}
		}
		if msg.ID == nil || sse != nil {
			result.Body.Close()
			if sse != nil {
				return sse.message, nil
			}
			return nil, nil
		}
		typ := strings.ToLower(strings.TrimSpace(strings.SplitN(result.Header.Get("Content-Type"), ";", 2)[0]))
		switch typ {
		case "application/json":
			defer result.Body.Close()
			data, e := io.ReadAll(io.LimitReader(result.Body, mcpMaxMessage+1))
			if e != nil || len(data) > mcpMaxMessage {
				return nil, ErrCapacity
			}
			if msg.Method == "initialize" {
				var init struct {
					Result struct {
						Version string `json:"protocolVersion"`
					} `json:"result"`
				}
				if json.Unmarshal(data, &init) == nil && mcpVersions[init.Result.Version] {
					version = init.Result.Version
				}
			}
			return func() (jsontext.Value, error) { return data, nil }, nil
		case "text/event-stream":
			replies := sseReader{bufio.NewReader(result.Body)}
			return replies.message, nil
		default:
			result.Body.Close()
			return nil, ErrMCP
		}
	}
	return nil
}

var errMCPCredential = errors.New("MCP credential rejected")

var mcpVersions = map[string]bool{mcpVersion: true, "2025-06-18": true, "2025-03-26": true, "2024-11-05": true}
