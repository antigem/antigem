package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"strings"
	"time"
)

func (m *Manager) createSession(ctx context.Context, v Viewer, a Authority) (string, error) {
	result, e := m.openSession(ctx, v, a.Actor, "session/new", "", false)
	return result.Session, e
}

// The HTTP response denotes durable takeover only. A single owner drains the
// model response even if the initiating viewer disconnects.
func (m *Manager) submit(v Viewer, actor, nonce, text string) error {
	return m.submitContent(v, actor, nonce, text, nil)
}

func (m *Manager) submitContent(v Viewer, actor, nonce, text string, parts []jsontext.Value) error {
	if nonce == "" || len(nonce) > 128 || (strings.TrimSpace(text) == "" && len(parts) == 0) || len(text) > 256<<10 {
		return ErrDenied
	}
	var media []any
	if len(parts) != 0 {
		job, e := m.accountOwner(v, actor)
		if e != nil {
			return e
		}
		media, e = job.blocks(parts, promptCapabilities(job.process.conn.peer))
		if e != nil {
			return e
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	r, err := m.viewer(v, actor)
	if err != nil {
		return err
	}
	if v.Lease != r.writer || r.management || r.closedSession || !r.grant.Write || !r.workspaceCurrent() || r.session == "" {
		return ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	held := c.controls.view.Held
	c.mu.Unlock()
	if held {
		return ErrControls
	}
	if r.process.conn.accountView().Blocked {
		return ErrAccount
	}
	if r.blocked {
		return ErrUnsettled
	}
	if r.turn != "" {
		return ErrConflict
	}
	// Slash commands must be the leading content of the first text block.
	blocks := []any{}
	if text != "" {
		blocks = append(blocks, map[string]string{"type": "text", "text": text})
	}
	blocks = append(blocks, media...)
	if prefs := r.profile.spec.Settings; prefs != nil && !r.contextSent {
		for _, block := range prefs.Context {
			blocks = append(blocks, map[string]string{"type": "text", "text": block.Text})
		}
	}
	input := map[string]any{"sessionId": r.session, "prompt": blocks}
	if r.dialect == 2 {
		input["idempotencyKey"] = nonce
	}
	params := encode(input)
	if params == nil || len(params)+128 > c.limits.Frame {
		return ErrCapacity
	}
	if err = m.journal.reserve(r.owner, nonce, hashKey("session/prompt", string(params))); err != nil {
		return err
	}
	pending, err := c.begin("session/prompt", params)
	if err != nil {
		if m.journal.settle(r.owner, nonce, "unsent") != nil {
			return ErrUnsettled
		}
		return err
	}
	r.turn = nonce
	r.contextSent = true
	m.all.Go(func() {
		raw, e := pending.await(r.ctx)
		if r.dialect == 2 {
			outcome := "unconfirmed"
			if e == nil && pending.pending.work != nil {
				timer := time.NewTimer(c.limits.Call)
				defer timer.Stop()
				select {
				case outcome = <-pending.pending.work.outcome:
				case <-timer.C:
				case <-r.ctx.Done():
				case <-c.Done():
				}
			} else {
				var fault *Fault
				if errors.As(e, &fault) {
					if fault.Code == -32800 {
						outcome = "cancelled"
					} else {
						outcome = "error"
					}
				}
			}
			m.finish(r, nonce, outcome)
			return
		}
		var result struct {
			Reason string `json:"stopReason"`
		}
		if e == nil {
			e = json.Unmarshal(raw, &result)
		}
		outcome := result.Reason
		switch outcome {
		case "end_turn", "refusal", "cancelled", "max_tokens", "max_turn_requests":
		default:
			outcome = "unconfirmed"
		}
		if e != nil {
			var fault *Fault
			if errors.As(e, &fault) {
				outcome = "error"
			} else {
				outcome = "unconfirmed"
			}
		}
		m.finish(r, nonce, outcome)
	})
	return nil
}

func (m *Manager) finish(r *run, nonce, outcome string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if r.turn != nonce {
		return
	}
	if outcome != "unconfirmed" && m.journal.settle(r.owner, nonce, outcome) != nil {
		outcome = "unconfirmed"
	}
	r.blocked = outcome == "unconfirmed"
	r.turn = ""
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.activity != nil {
		c.activity.prompt = nil
	}
	if c.err == nil {
		c.emit(Event{Kind: "turn_end", Method: "session/prompt", Params: encode(map[string]string{"nonce": nonce, "stopReason": outcome})})
	}
}

// V1 session/cancel ends pending permission dialogs. A stop is scoped to
// the submitted nonce so a late button cannot cancel another conversation.
func (m *Manager) cancelTurn(v Viewer, actor, nonce string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, err := m.viewer(v, actor)
	if err != nil {
		return err
	}
	if v.Lease != r.writer || !r.grant.Write || r.turn == "" || r.turn != nonce {
		return ErrStale
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if r.dialect == 2 {
		return c.enqueue(frame{Method: "session/cancel", Params: encode(map[string]string{"sessionId": r.session})}, "")
	}
	active := false
	for _, request := range c.wait {
		if request.method == "session/prompt" {
			active = true
			break
		}
	}
	if !active || c.stoppingTurn {
		return nil
	}
	if err = c.enqueue(frame{Method: "session/cancel", Params: encode(map[string]string{"sessionId": r.session})}, ""); err != nil {
		return err
	}
	c.stoppingTurn = true
	for key, p := range c.incoming {
		if p.event.Method != "session/request_permission" {
			continue
		}
		if err = c.cancelCallback(key); err != nil {
			return err
		}
	}
	return nil
}

type permission struct {
	Session string `json:"sessionId"`
	Options []struct {
		ID   string `json:"optionId"`
		Kind string `json:"kind"`
	} `json:"options"`
}

func (m *Manager) decide(v Viewer, actor, ticket, choice string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, err := m.viewer(v, actor)
	if err != nil {
		return err
	}
	if v.Lease != r.writer || !r.grant.Decide || !r.workspaceCurrent() {
		return ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return ErrAccount
	}
	for key, cb := range c.incoming {
		if cb.event.Ticket != ticket || cb.event.Method != "session/request_permission" {
			continue
		}
		var req permission
		if json.Unmarshal(cb.event.Params, &req) != nil {
			return ErrDenied
		}
		if req.Session != r.session {
			if choice == "cancel" && c.activity != nil && c.activity.nodes[req.Session] != nil {
				return c.cancelCallback(key)
			}
			return ErrDenied
		}
		if r.turn == "" && (c.activity == nil || c.activity.nodes[r.session] == nil || !c.activity.nodes[r.session].active) {
			return ErrDenied
		}
		if choice == "cancel" {
			return c.cancelCallback(key)
		}
		if choice != "allow_once" && choice != "reject_once" {
			return ErrDenied
		}
		selected := ""
		seen := map[string]bool{}
		for _, o := range req.Options {
			if o.ID == "" || seen[o.ID] {
				return ErrProtocol
			}
			seen[o.ID] = true
			if o.Kind == choice {
				if selected != "" {
					return ErrDenied
				}
				selected = o.ID
			}
		}
		if selected == "" {
			return ErrDenied
		}
		result := encode(map[string]any{"outcome": map[string]string{"outcome": "selected", "optionId": selected}})
		return c.answer(key, cb, frame{ID: cb.id, Result: result}, "answered")
	}
	return ErrStale
}
