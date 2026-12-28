package acp

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
)

const mcpMaxMessage = 2 << 20

type mcpSSE struct {
	id       string
	done     chan struct{}
	messages chan []byte
}

func mcpClient() *http.Client {
	return &http.Client{
		Transport:     &http.Transport{Proxy: nil, MaxConnsPerHost: 10, IdleConnTimeout: time.Minute, ResponseHeaderTimeout: maxTerminalRuntime + time.Minute},
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
}

// MCPStdio adapts the isolated agent subprocess's stdin/stdout to the
// single selected service, never to a general application RPC.
func MCPStdio(input io.Reader, output io.Writer) int {
	address, key := os.Getenv("ANTIGEM_MCP_ADDRESS"), os.Getenv("ANTIGEM_MCP_GRANT")
	u, e := url.Parse(address)
	if e != nil || u.Scheme != "http" || !net.ParseIP(u.Hostname()).IsLoopback() || u.Port() == "" || u.Path != mcpPath ||
		u.RawQuery != "" || u.User != nil || u.Fragment != "" || !mcpName.MatchString(key) {
		return 2
	}
	reader := bufio.NewReader(input)
	client := mcpClient()
	defer client.CloseIdleConnections()
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	var locker sync.Mutex
	var workers sync.WaitGroup
	defer func() { stop(); workers.Wait() }()
	limit := make(chan struct{}, 8)
	post := func(data []byte, expected jsontext.Value) bool {
		end, cancel := context.WithTimeout(ctx, maxTerminalRuntime+time.Minute)
		defer cancel()
		req, err := http.NewRequestWithContext(end, http.MethodPost, address, bytes.NewReader(data))
		if err != nil {
			return false
		}
		req.Header.Set("Authorization", "Bearer "+key)
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Accept", "application/json, text/event-stream")
		response, err := client.Do(req)
		if err != nil {
			return false
		}
		defer response.Body.Close()
		if response.StatusCode == http.StatusAccepted {
			return expected == nil
		}
		body, err := io.ReadAll(io.LimitReader(response.Body, mcpMaxMessage+1))
		if err != nil || response.StatusCode != 200 || len(body) > mcpMaxMessage || !validJSON(body) {
			return false
		}
		var result frame
		if json.Unmarshal(body, &result) != nil || !bytes.Equal(result.ID, expected) || result.Method != "" || result.RPC != "2.0" {
			return false
		}
		locker.Lock()
		defer locker.Unlock()
		_, err = output.Write(append(encode(result), '\n'))
		return err == nil
	}
	for {
		line, err := readFrame(reader, mcpMaxMessage)
		if err == io.EOF {
			return 0
		}
		var request frame
		if err != nil || !validJSON(line) || json.Unmarshal(line, &request) != nil || request.RPC != "2.0" || request.Method == "" {
			return 1
		}
		if request.Method != "tools/call" {
			if !post(line, request.ID) {
				return 1
			}
			continue
		}
		select {
		case limit <- struct{}{}:
			data := bytes.Clone(line)
			workers.Go(func() {
				defer func() { <-limit }()
				if !post(data, request.ID) {
					fail := rpcError(request.ID, -32603)
					fail.RPC = "2.0"
					locker.Lock()
					_, _ = output.Write(append(encode(fail), '\n'))
					locker.Unlock()
				}
			})
		default:
			return 1
		}
	}
}

func (g *mcpGrant) serveSSE(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		g.mu.Lock()
		stream := g.sse
		g.mu.Unlock()
		if stream == nil || r.URL.RawQuery != "id="+stream.id {
			w.WriteHeader(404)
			return
		}
		g.serveMessage(w, r, stream)
		return
	}
	if r.Method != http.MethodGet || r.URL.RawQuery != "" {
		w.WriteHeader(405)
		return
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		w.WriteHeader(503)
		return
	}
	g.mu.Lock()
	if g.sse != nil {
		g.mu.Unlock()
		w.WriteHeader(409)
		return
	}
	stream := &mcpSSE{id: rand.Text(), done: make(chan struct{}), messages: make(chan []byte, 10)}
	g.sse = stream
	g.mu.Unlock()
	defer func() {
		g.mu.Lock()
		g.sse = nil
		close(stream.done)
		g.mu.Unlock()
	}()
	w.Header().Set("Content-Type", "text/event-stream")
	if _, e := io.WriteString(w, "event: endpoint\ndata: "+mcpPath+"/sse?id="+stream.id+"\n\n"); e != nil {
		return
	}
	flusher.Flush()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-g.ctx.Done():
			return
		case data := <-stream.messages:
			if _, e := w.Write(append(append([]byte("event: message\ndata: "), data...), '\n', '\n')); e != nil {
				return
			}
			flusher.Flush()
		}
	}
}

func (g *mcpGrant) serveMessage(w http.ResponseWriter, r *http.Request, stream *mcpSSE) {
	if version := r.Header.Get("MCP-Protocol-Version"); version != "" && !mcpVersions[version] {
		w.WriteHeader(400)
		return
	}
	if t := strings.ToLower(strings.TrimSpace(strings.SplitN(r.Header.Get("Content-Type"), ";", 2)[0])); t != "application/json" {
		w.WriteHeader(415)
		return
	}
	raw, e := io.ReadAll(http.MaxBytesReader(w, r.Body, mcpMaxMessage))
	var msg frame
	if e != nil || !validJSON(raw) || json.Unmarshal(raw, &msg) != nil || msg.RPC != "2.0" || msg.Method == "" || msg.Error != nil || msg.Result != nil {
		w.WriteHeader(400)
		return
	}
	if msg.ID == nil {
		g.notify(msg)
		w.WriteHeader(202)
		return
	}
	id, ok := keyOf(msg.ID, 2)
	if !ok {
		w.WriteHeader(400)
		return
	}
	select {
	case g.limit <- struct{}{}:
	default:
		w.WriteHeader(429)
		return
	}
	g.mu.Lock()
	if g.seen[id] || len(g.seen) >= 4096 || g.status.Revoked {
		g.mu.Unlock()
		<-g.limit
		w.WriteHeader(409)
		return
	}
	ctx, cancel := context.WithTimeout(g.ctx, maxTerminalRuntime)
	g.requests[id] = cancel
	g.seen[id] = true
	g.mu.Unlock()
	run := func() []byte {
		defer func() {
			g.mu.Lock()
			delete(g.requests, id)
			g.mu.Unlock()
			cancel()
			<-g.limit
		}()
		reply := g.respond(ctx, msg)
		reply.RPC = "2.0"
		data := encode(reply)
		if len(data) == 0 || len(data) > mcpMaxMessage {
			fail := rpcError(msg.ID, -32603)
			fail.RPC = "2.0"
			return encode(fail)
		}
		return data
	}
	if stream != nil {
		w.WriteHeader(202)
		go func() {
			data := run()
			select {
			case <-stream.done:
			case <-g.ctx.Done():
			case stream.messages <- data:
			}
		}()
		return
	}
	w.Header().Set("Content-Type", "application/json")
	data := run()
	if g.ctx.Err() != nil {
		w.WriteHeader(403)
		return
	}
	_, _ = w.Write(data)
}

func (g *mcpGrant) notify(msg frame) {
	switch msg.Method {
	case "notifications/cancelled":
		var q struct {
			ID jsontext.Value `json:"requestId"`
		}
		if json.Unmarshal(msg.Params, &q) != nil {
			return
		}
		id, ok := keyOf(q.ID, 2)
		if !ok {
			return
		}
		g.mu.Lock()
		if cancel := g.requests[id]; cancel != nil {
			cancel()
		}
		g.mu.Unlock()
	case "notifications/initialized":
		g.mu.Lock()
		if g.started && g.protocol != "" {
			g.status.Initialized = true
		}
		g.mu.Unlock()
	}
}
