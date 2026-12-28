package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"time"
)

// MCP service calls are local requests with their own answer channel. Never
// send a synthetic v1 JSON-RPC callback or response to a v2 connection.
type mcpCallback struct {
	ctx      context.Context
	response chan frame
}

func (c *Conn) hasMCPTool(name string) bool {
	g := c.mcpTools[name]
	return g != nil && g.ctx.Err() == nil
}

func (g *mcpGrant) appCall(ctx context.Context, tool string, args jsontext.Value) (jsontext.Value, error) {
	if g.spec.app != tool || !g.current(true) {
		return nil, ErrDenied
	}
	r := g.run
	c := r.process.conn
	m := g.manager
	m.mu.Lock()
	session := r.session
	working := r.turn != ""
	m.mu.Unlock()
	if tool == "session_status" {
		return mcpResult(string(encode(map[string]any{"protocolVersion": r.dialect, "foregroundSubmission": working})), false), nil
	}
	var fields map[string]jsontext.Value
	if len(args) > 300<<10 || json.Unmarshal(args, &fields) != nil || fields == nil || fields["sessionId"] != nil {
		return nil, ErrDenied
	}
	fields["sessionId"] = encode(session)
	raw := encode(fields)
	now := time.Now()
	d := &Decision{Ticket: rand.Text(), Created: now.UnixMilli(), Expires: now.Add(c.limits.Decision).UnixMilli(), Description: "MCP · " + g.spec.public.Name}
	d.Proof = hashKey(c.generation, g.key, d.Ticket, string(raw))
	key := "mcp/" + d.Ticket
	call := &mcpCallback{ctx: ctx, response: make(chan frame, 1)}
	id := encode(d.Ticket)
	c.mu.Lock()
	if c.err != nil || c.auth.blocked || c.auth.epoch != g.epoch || !c.hasMCPTool(tool) || c.stoppingTurn || len(c.incoming) >= c.limits.InFlight || c.held+len(raw) > c.limits.History {
		c.mu.Unlock()
		return nil, ErrDenied
	}
	var err error
	switch tool {
	case "read_text_file", "write_text_file":
		var q textRequest
		if json.Unmarshal(raw, &q, json.RejectUnknownMembers(true)) != nil {
			err = ErrFileFormat
		} else {
			err = c.prepareFileOffer(frame{Method: "fs/" + tool, Params: raw}, d)
		}
	case "run_command":
		var q terminalCreate
		if json.Unmarshal(raw, &q, json.RejectUnknownMembers(true)) != nil {
			err = ErrTerminal
		} else {
			err = c.prepareTerminalOffer(frame{Method: "terminal/create", Params: raw}, d)
		}
	default:
		err = ErrDenied
	}
	if err != nil {
		c.mu.Unlock()
		return nil, err
	}
	event := c.emit(Event{Kind: "request", Method: "mcp/tool", Ticket: d.Ticket, Params: encode(map[string]string{"sessionId": session, "mode": d.Kind})})
	cb := &callback{id: id, event: event, decision: d, bytes: len(raw), mcp: call}
	c.incoming[key] = cb
	c.held += cb.bytes
	expire := func() {
		c.mu.Lock()
		if c.incoming[key] == cb {
			_ = c.cancelCallback(key)
		}
		c.mu.Unlock()
	}
	cb.timer = time.AfterFunc(c.limits.Decision, expire)
	c.mu.Unlock()
	var result frame
	select {
	case <-ctx.Done():
		expire()
		return nil, ctx.Err()
	case <-c.done:
		return nil, ErrClosed
	case result = <-call.response:
	}
	if result.Error != nil || !g.current(true) {
		return nil, ErrDenied
	}
	switch tool {
	case "read_text_file":
		var out struct {
			Content string `json:"content"`
		}
		if json.Unmarshal(result.Result, &out) != nil {
			return nil, ErrProtocol
		}
		return mcpResult(out.Content, false), nil
	case "write_text_file":
		return mcpResult("Change verified.", false), nil
	case "run_command":
		var out struct {
			ID string `json:"terminalId"`
		}
		if json.Unmarshal(result.Result, &out) != nil || out.ID == "" {
			return nil, ErrProtocol
		}
		c.mu.Lock()
		job := c.terminals.jobs[out.ID]
		c.mu.Unlock()
		if job == nil {
			return nil, ErrTerminalGone
		}
		defer func() { c.mu.Lock(); c.terminals.release(out.ID); c.mu.Unlock() }()
		select {
		case <-ctx.Done():
			_ = job.terminate("stopped")
			return nil, ctx.Err()
		case <-job.done:
		}
		snap := job.snapshot(128 << 10)
		if job.row().Interrupted {
			return nil, ErrUnsettled
		}
		return mcpResult(string(encode(snap)), snap.Exit == nil || snap.Exit.ExitCode == nil || *snap.Exit.ExitCode != 0), nil
	}
	return nil, ErrDenied
}
