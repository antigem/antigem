package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"time"

	"gemini-server/pkg/acp/internal/contract"
	"github.com/google/uuid"
)

// All peer messages enter here in read order. No user code or blocking IO is
// called under the lock. Replies and notifications share the same sequence.
func (c *Conn) receive(raw []byte) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.err != nil {
		return c.err
	}
	c.log.counts.Received++
	if !validJSON(raw) {
		return c.reject(nil, -32700)
	}
	if jsontext.Value(raw).Kind() != '{' {
		return c.reject(nil, -32600)
	}
	var f frame
	if json.Unmarshal(raw, &f) != nil {
		return c.reject(nil, -32600)
	}
	key, valid := keyOf(f.ID, c.peer.Version)
	if f.Method == "" && (f.Result != nil || f.Error != nil) {
		if !valid || f.RPC != "2.0" || f.Params != nil || f.Result != nil && f.Error != nil {
			return ErrProtocol
		}
		return c.complete(key, f)
	}
	if f.Method == "" || f.RPC != "2.0" || f.Result != nil || f.Error != nil || f.ID != nil && !valid {
		if f.Method != "" && f.ID == nil {
			c.log.counts.Ignored++
			return nil
		}
		if !valid {
			f.ID = nil
		}
		return c.reject(f.ID, -32600)
	}
	if c.peer.Version == 0 {
		if f.ID == nil {
			c.log.counts.Ignored++
			return nil
		}
		return c.reject(f.ID, -32600)
	}
	m, ok := contract.Lookup(c.peer.Version, f.Method)
	if f.ID == nil {
		if !ok || !m.Notification || m.Receiver == contract.Agent || f.Params.Kind() != '{' {
			c.log.counts.Ignored++
			return nil
		}
		if f.Method == "$/cancel_request" {
			var msg struct {
				ID jsontext.Value `json:"requestId"`
			}
			if json.Unmarshal(f.Params, &msg) == nil {
				id, ok := keyOf(msg.ID, c.peer.Version)
				if ok && c.incoming[id] != nil {
					return c.cancelCallback(id)
				}
			}
			c.log.counts.Ignored++
			return nil
		}
		if !c.features.allows(f.Method, f.Params) || (f.Method == "auth/status_update" && !c.peer.Supports("auth.status")) {
			c.log.counts.Ignored++
			return nil
		}
		if f.Method == "session/update" {
			var params struct {
				Session string `json:"sessionId"`
				Update  struct {
					Tag string `json:"sessionUpdate"`
				} `json:"update"`
			}
			if json.Unmarshal(f.Params, &params) != nil || params.Session == "" || params.Update.Tag == "" {
				return ErrProtocol
			}
			if c.activity != nil {
				if err := c.activity.update(f.Params); err != nil {
					return err
				}
			}
			if c.peer.Version == 1 && !c.features.Children {
				switch params.Update.Tag {
				case "subagent_update", "session_message", "session_message_chunk":
					return ErrProtocol
				}
			}
		}
		c.emit(Event{Kind: "notification", Method: f.Method, Params: f.Params})
		return nil
	}
	if _, duplicate := c.incoming[key]; duplicate {
		return ErrProtocol
	}
	if !ok || m.Notification || m.Receiver != contract.Client {
		return c.reject(f.ID, -32601)
	}
	if f.Params.Kind() != '{' {
		return c.reject(f.ID, -32602)
	}
	if c.stoppingTurn && f.Method == "session/request_permission" {
		return c.enqueue(frame{ID: f.ID, Result: jsontext.Value(`{"outcome":{"outcome":"cancelled"}}`)}, "")
	}
	if !c.features.allows(f.Method, f.Params) {
		return c.reject(f.ID, -32601)
	}
	if len(c.incoming) >= c.limits.InFlight || c.held+len(f.Params) > c.limits.History {
		return c.reject(f.ID, -32603)
	}
	ticket := uuid.NewString()
	event := c.emit(Event{Kind: "request", Method: f.Method, Ticket: ticket, Params: f.Params})
	cb := &callback{id: f.ID, event: event}
	c.incoming[key] = cb
	c.held += len(f.Params)
	cb.timer = time.AfterFunc(c.limits.Decision, func() {
		c.mu.Lock()
		var err error
		if c.incoming[key] == cb {
			err = c.cancelCallback(key)
		}
		c.mu.Unlock()
		if err != nil {
			c.stop(err)
		}
	})
	return nil
}

func (c *Conn) reject(id jsontext.Value, code int) error {
	c.log.counts.Rejected++
	return c.enqueue(rpcError(id, code), "")
}

func (c *Conn) complete(key string, f frame) error {
	p := c.wait[key]
	if p == nil || !p.started {
		c.log.counts.Ignored++
		return nil
	}
	var err error
	if f.Error != nil {
		var e struct {
			Code    *int           `json:"code"`
			Message *string        `json:"message"`
			Data    jsontext.Value `json:"data"`
		}
		if json.Unmarshal(f.Error, &e) != nil || e.Code == nil || e.Message == nil {
			return ErrProtocol
		}
		err = &Fault{*e.Code, *e.Message, e.Data}
	} else if p.method == "initialize" {
		peer, invalid := decodeHello(c.pref, f.Result)
		if invalid != nil {
			err = invalid
		} else {
			c.peer = peer
			if peer.Version == 1 && c.pref == PreferPreview {
				c.features = ClientFeatures{}
			}
		}
	}
	if p.work != nil && err == nil {
		if e := p.work.ack(f.Result); e != nil {
			return e
		}
		c.emit(Event{Kind: "inserted", Method: p.method, Params: encode(map[string]string{"messageId": p.work.accepted})})
	}
	if p.method == "session/prompt" && c.peer.Version == 1 {
		c.stoppingTurn = false
		for incoming, request := range c.incoming {
			if request.event.Method == "session/request_permission" {
				if e := c.cancelCallback(incoming); e != nil {
					return e
				}
			}
		}
	}
	delete(c.wait, key)
	kind := "response"
	if err != nil {
		kind = "failure"
	}
	c.emit(Event{Kind: kind, Method: p.method})
	p.done <- result{f.Result, err}
	return nil
}

func (c *Conn) cancelCallback(key string) error {
	cb := c.incoming[key]
	reply := rpcError(cb.id, -32800)
	switch cb.event.Method {
	case "session/request_permission":
		reply = frame{ID: cb.id, Result: jsontext.Value(`{"outcome":{"outcome":"cancelled"}}`)}
	case "elicitation/create":
		reply = frame{ID: cb.id, Result: jsontext.Value(`{"action":"cancel"}`)}
	}
	return c.answer(key, cb, reply, "cancelled")
}

func (c *Conn) answer(key string, cb *callback, f frame, kind string) error {
	if err := c.enqueue(f, ""); err != nil {
		return err
	}
	cb.timer.Stop()
	delete(c.incoming, key)
	c.held -= len(cb.event.Params)
	c.emit(Event{Kind: kind, Method: cb.event.Method, Ticket: cb.event.Ticket})
	return nil
}

// Reply is for the trusted service owner. Tickets are scoped to the current
// stream, never reused when the peer recycles an id, and consumed exactly once.
func (c *Conn) Reply(generation, ticket string, body jsontext.Value, fault *Fault) error {
	if generation != c.generation || ticket == "" {
		return ErrStale
	}
	if fault == nil && (len(body) > c.limits.Frame || body.Kind() != '{' || !validJSON(body)) {
		return ErrProtocol
	}
	if fault != nil && (len(body) > 0 || len(fault.Message)+len(fault.Data) > c.limits.Frame) {
		return ErrProtocol
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for key, cb := range c.incoming {
		if cb.event.Ticket != ticket {
			continue
		}
		f := frame{ID: cb.id, Result: body}
		if fault != nil {
			f.Error = encode(fault)
			if f.Error == nil {
				return ErrProtocol
			}
		}
		return c.answer(key, cb, f, "answered")
	}
	return ErrStale
}
