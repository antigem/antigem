package acp

import (
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"strings"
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
	if !ok && f.ID == nil {
		c.displayNotification(f, time.Now())
	}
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
		if f.Method == "auth/status_update" {
			return c.updateAccount(f.Params)
		}
		if f.Method == "elicitation/complete" {
			var done struct {
				ID string `json:"elicitationId"`
			}
			if json.Unmarshal(f.Params, &done) != nil || done.ID == "" {
				return nil
			}
			if owner, ok := c.auth.urls[done.ID]; !ok || owner != "" {
				c.log.counts.Ignored++
				return nil
			}
			delete(c.auth.urls, done.ID)
			c.emit(Event{Kind: "notification", Method: f.Method})
			return nil
		}
		if f.Method == "session/update" {
			var params struct {
				Session string `json:"sessionId"`
				Update  struct {
					Tag string         `json:"sessionUpdate"`
					Raw jsontext.Value `json:"rawInput"`
				} `json:"update"`
			}
			if json.Unmarshal(f.Params, &params) != nil || params.Session == "" || params.Update.Tag == "" {
				return ErrProtocol
			}
			if !contract.KnownUpdate(c.peer.Version, params.Update.Tag) {
				c.compatibility.updates++
			}
			if c.stage != nil {
				current, e := c.stage.add(f.Params)
				if e != nil {
					return e
				}
				if len(current) > 0 && c.activity != nil {
					return c.activity.update(current)
				}
				return nil
			}
			if c.managed && c.controls.session != "" {
				if !c.knownSession(params.Session) {
					c.unannounced = true
					c.emit(Event{Kind: "unavailable_session"})
					return nil
				}
				if params.Update.Tag == "subagent_update" || params.Update.Tag == "state_update" {
					var update struct {
						Update jsontext.Value `json:"update"`
					}
					if json.Unmarshal(f.Params, &update) != nil {
						return ErrProtocol
					}
					if err := c.patchBranch(params.Session, update.Update, false); err != nil {
						return err
					}
				}
				if c.peer.Version == 1 && c.endedPrompt && params.Session == c.controls.session && len(c.branches) > 0 &&
					(params.Update.Tag == "agent_message_chunk" || params.Update.Tag == "tool_call") && c.parentFollowup == "" {
					c.parentFollowup = rand.Text()
				}
			}
			switch params.Update.Tag {
			case "tool_call", "tool_call_update", "terminal_update":
				if params.Update.Raw != nil {
					c.compatibility.opaque++
				}
				c.trackItem(f.Params)
				if err := c.withdrawChanged(f.Params); err != nil {
					return err
				}
			}
			switch params.Update.Tag {
			case "config_option_update", "available_commands_update", "current_mode_update":
				if err := c.controlsUpdate(f.Params); err != nil {
					return err
				}
			}
			if c.activity != nil {
				if err := c.activity.update(f.Params); err != nil {
					return err
				}
				if c.capture != nil && params.Update.Tag == "state_update" && params.Session == c.controls.session {
					if node := c.activity.nodes[params.Session]; node != nil && node.State == "idle" && node.Epoch > 0 {
						c.capture.ended = true
					}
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
	if c.stage != nil && c.stage.replay {
		switch f.Method {
		case "session/request_permission":
			return c.enqueue(frame{ID: f.ID, Result: encode(map[string]any{"outcome": map[string]string{"outcome": "cancelled"}})}, "")
		case "elicitation/create":
			return c.enqueue(frame{ID: f.ID, Result: encode(map[string]string{"action": "cancel"})}, "")
		default:
			return c.reject(f.ID, -32800)
		}
	}
	stopping := c.afterCancel(f.Method, f.Params)
	if stopping && (f.Method == "terminal/create" || f.Method == "fs/read_text_file" || f.Method == "fs/write_text_file") {
		return c.reject(f.ID, -32800)
	}
	if stopping && f.Method == "elicitation/create" {
		return c.enqueue(frame{ID: f.ID, Result: encode(map[string]string{"action": "cancel"})}, "")
	}
	if stopping && f.Method == "session/request_permission" {
		return c.enqueue(frame{ID: f.ID, Result: jsontext.Value(`{"outcome":{"outcome":"cancelled"}}`)}, "")
	}
	if !c.features.allows(f.Method, f.Params) {
		if f.Method == "elicitation/create" && (c.features.Forms || c.features.URLs) {
			return c.reject(f.ID, -32602)
		}
		return c.reject(f.ID, -32601)
	}
	if len(c.incoming) >= c.limits.InFlight || c.held+len(f.Params) > c.limits.History {
		return c.reject(f.ID, -32603)
	}
	if c.auth.blocked {
		return c.reject(f.ID, -32800)
	}
	if c.managed && strings.HasPrefix(f.Method, "terminal/") && f.Method != "terminal/create" {
		return c.terminalMethod(key, f)
	}
	ticket := uuid.NewString()
	var browser *BrowserRequest
	var decision *Decision
	original := len(f.Params)
	if c.managed {
		var e error
		decision, e = c.offer(f, ticket)
		if e != nil {
			return c.reject(f.ID, -32602)
		}
		if decision != nil {
			original = max(original, len(encode(decision)))
			if c.held+original > c.limits.History {
				if decision.external != "" {
					delete(c.auth.urls, decision.external)
				}
				return c.reject(f.ID, -32603)
			}
			f.Params = encode(map[string]string{"sessionId": decision.Session, "mode": decision.Kind})
		}
	}
	if decision == nil && f.Method == "elicitation/create" {
		var kind struct {
			Mode string `json:"mode"`
		}
		if json.Unmarshal(f.Params, &kind) == nil && kind.Mode == "url" {
			var err error
			browser, err = c.browserRequest(f.Params, ticket)
			if err != nil {
				return c.reject(f.ID, -32602)
			}
			f.Params = encode(map[string]string{"mode": "url", "host": browser.Host})
		}
	}
	event := c.emit(Event{Kind: "request", Method: f.Method, Ticket: ticket, Params: f.Params})
	cb := &callback{id: f.ID, event: event, browser: browser, decision: decision, bytes: original}
	c.incoming[key] = cb
	c.held += original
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
		if *e.Code == -32601 {
			c.refused(p.method)
		}
		if *e.Code == -32000 {
			if e := c.accountChange(AuthStatus{State: "unauthenticated"}, true); e != nil {
				return e
			}
		}
	} else if p.method == "initialize" {
		peer, invalid := decodeHello(c.pref, f.Result)
		if invalid != nil {
			err = invalid
		} else {
			methods, e := authMethods(peer)
			if e != nil {
				return e
			}
			c.auth = authBook{methods: methods, status: AuthStatus{State: "unknown"}, epoch: 1}
			c.peer = peer
			c.compatibility.initialize(peer)
			if peer.Version == 1 && c.pref == PreferPreview {
				c.features = ClientFeatures{}
			}
		}
	}
	if p.method == "auth/status" && err == nil {
		if e := c.updateAccount(f.Result); e != nil {
			return e
		}
	}
	if p.method == "auth/login" || p.method == "authenticate" || p.method == "auth/logout" || p.method == "logout" {
		if e := c.closeAuthRequests(key); e != nil {
			return e
		}
		if err == nil && f.Result.Kind() != '{' {
			return ErrProtocol
		}
	}
	if p.method == "session/set_config_option" && err == nil {
		if e := c.confirmOption(f.Result); e != nil {
			return e
		}
	}
	if p.work != nil && err == nil {
		if e := p.work.ack(f.Result); e != nil {
			return e
		}
		c.emit(Event{Kind: "inserted", Method: p.method, Params: encode(map[string]string{"messageId": p.work.accepted})})
	}
	if e := c.closeAuthRequests(key); e != nil {
		return e
	}
	if p.method == "session/prompt" && c.peer.Version == 1 {
		c.stoppingTurn = false
		c.endedPrompt = true
		if c.capture != nil {
			c.capture.ended = true
		}
		for key := range c.toolDetails {
			if key[0] == c.controls.session {
				delete(c.toolDetails, key)
			}
		}
		for incoming, request := range c.incoming {
			if !c.rootRequest(request) {
				continue
			}
			if request.decision != nil || request.event.Method == "session/request_permission" || request.event.Method == "elicitation/create" {
				if e := c.cancelCallback(incoming); e != nil {
					return e
				}
			}
		}
	}
	// A trusted caller can issue session/new directly through the receipt
	// dispatcher. Bind its confirmed ID before an adjacent callback arrives.
	if c.managed && p.method == "session/new" && c.stage == nil && err == nil && c.controls.session == "" {
		var opened struct {
			ID string `json:"sessionId"`
		}
		if json.Unmarshal(f.Result, &opened) != nil || !validID(opened.ID) {
			return ErrProtocol
		}
		c.controls.session = opened.ID
	}
	if stage := c.stage; stage != nil && stage.method == p.method {
		c.stage = nil
		if err == nil {
			err = stage.finish(f.Result, Cursor{c.generation, c.log.seq + 1})
			if err == nil {
				err = c.setupControls(stage)
			}
			if err == nil && c.activity != nil {
				err = c.activity.register(stage.root)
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
	if cb.decision != nil && cb.decision.external != "" {
		delete(c.auth.urls, cb.decision.external)
	}
	if cb.browser != nil {
		delete(c.auth.urls, cb.browser.id)
	}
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
	if cb.mcp != nil {
		cb.mcp.response <- f
	} else if err := c.enqueue(f, ""); err != nil {
		return err
	}
	cb.timer.Stop()
	if cb.cancel != nil {
		close(cb.cancel)
	}
	delete(c.incoming, key)
	c.held -= cb.bytes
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
		if cb.internal || cb.decision != nil || cb.browser != nil {
			return ErrDenied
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
