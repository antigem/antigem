package acp

import (
	"context"
	"slices"
	"time"
)

type TerminalAction struct {
	Session string `json:"sessionId,omitempty"`
	ID      string `json:"id,omitempty"`
	Kind    string `json:"kind,omitempty"`
	Review  string `json:"review,omitempty"`
	Network bool   `json:"network,omitempty"`
	Account bool   `json:"account,omitempty"`
}
type TerminalList struct {
	Enabled bool          `json:"enabled"`
	Jobs    []TerminalRow `json:"jobs"`
	Items   []LiveItem    `json:"items"`
	Prior   []TerminalRow `json:"prior"`
}

func (m *Manager) approveTerminal(op string, q localRequest, actor string) (any, error) {
	t, e := m.effectOwner(q.Viewer, actor, q.Ticket, q.Answer.Proof, true)
	if e != nil {
		return nil, e
	}
	command := *t.cb.decision.command
	if op == "terminal_review" {
		review, e := planTerminal(t.r, command, t.roots)
		if e != nil {
			return nil, e
		}
		e = m.withCurrent(t, func(c *Conn) error {
			if t.cb.decision.claim != "" || !c.features.Terminal {
				return ErrStale
			}
			if t.cb.commands == nil {
				t.cb.commands = make(map[string]*terminalPlan)
			}
			if t.cb.commands[q.Viewer.Lease] == nil && len(t.cb.commands) >= 8 {
				return ErrCapacity
			}
			t.cb.commands[q.Viewer.Lease] = review
			return nil
		})
		return review.view, e
	}
	if op != "terminal_start" || !q.Trust || !q.Job.Network || !q.Job.Account {
		return nil, ErrDenied
	}
	principal, e := m.filePrincipal(t.r, t.r.grant.Workspace)
	if e != nil {
		return nil, e
	}
	c := t.r.process.conn
	var review *terminalPlan
	e = m.withCurrent(t, func(c *Conn) error {
		review = t.cb.commands[q.Viewer.Lease]
		if !c.features.Terminal || review == nil || t.cb.decision.claim != "" || review.view.ID != q.Job.Review {
			return ErrStale
		}
		if c.terminals.starting+len(c.terminals.jobs) >= maxTerminals {
			return ErrCapacity
		}
		t.cb.decision.claim = q.Viewer.Lease
		c.terminals.starting++
		c.workers.Add(1)
		return nil
	})
	if e != nil {
		return nil, e
	}
	defer func() {
		c.mu.Lock()
		c.terminals.starting--
		c.mu.Unlock()
		c.workers.Done()
	}()
	authorized := func() bool {
		return m.withCurrent(t, func(c *Conn) error {
			if !c.features.Terminal || t.cb.decision.claim != q.Viewer.Lease {
				return ErrStale
			}
			return nil
		}) == nil
	}
	job, launchErr := launchTerminal(t.r.ctx, review, m.journal, principal, command.Session, authorized)
	if job != nil {
		lifetime := t.r.ctx
		if t.cb.mcp != nil {
			lifetime = t.cb.mcp.ctx
		}
		c.workers.Go(func() { job.supervise(lifetime, c) })
	}
	if launchErr != nil {
		_ = m.withCurrent(t, func(c *Conn) error { return c.answer(t.key, t.cb, rpcError(t.cb.id, -32603), "answered") })
		return nil, launchErr
	}
	row := job.row()
	e = m.withCurrent(t, func(c *Conn) error {
		if !c.features.Terminal || t.cb.decision.claim != q.Viewer.Lease {
			return ErrStale
		}
		if c.terminals.jobs == nil {
			c.terminals.jobs = map[string]*terminalJob{}
		}
		c.terminals.jobs[row.ID] = job
		return c.answer(t.key, t.cb, frame{ID: t.cb.id, Result: encode(map[string]string{"terminalId": row.ID})}, "answered")
	})
	if e != nil {
		_ = job.terminate("stopped")
		return nil, ErrUnsettled
	}
	return row, nil
}

func (m *Manager) terminalOperation(ctx context.Context, op string, q localRequest, actor string) (any, error) {
	if op == "terminal_review" || op == "terminal_start" {
		return m.approveTerminal(op, q, actor)
	}
	r, e := m.accountOwner(q.Viewer, actor)
	if e != nil {
		return nil, e
	}
	c := r.process.conn
	if op == "item_cancel" {
		if !q.Trust || r.dialect != 2 {
			return nil, ErrDenied
		}
		return m.cancelLiveItem(ctx, r, q, actor)
	}
	if op == "terminal_jobs" {
		principal, e := m.filePrincipal(r, r.grant.Workspace)
		if e != nil {
			return nil, e
		}
		var old []TerminalRow
		if r.profile.spec.Features.Terminal {
			old, e = m.journal.terminalHistory(principal)
			if e != nil {
				return nil, e
			}
		}
		c.mu.Lock()
		defer c.mu.Unlock()
		if c.auth.blocked {
			return nil, ErrAccount
		}
		out := TerminalList{Enabled: r.dialect == 1 && c.features.Terminal || c.hasMCPTool("run_command")}
		known := make(map[string]bool)
		for id, job := range c.terminals.jobs {
			out.Jobs = append(out.Jobs, job.row())
			known[id] = true
		}
		for _, job := range c.terminals.recent {
			row := job.row()
			out.Jobs = append(out.Jobs, row)
			known[row.ID] = true
		}
		for _, row := range old {
			if !known[row.ID] {
				out.Prior = append(out.Prior, row)
			}
		}
		slices.SortFunc(out.Jobs, func(a, b TerminalRow) int { return int(b.Created - a.Created) })
		out.Items = c.liveItems()
		return out, nil
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	current, e := m.viewer(q.Viewer, actor)
	if e != nil || current != r || r.writer != q.Viewer.Lease || !r.workspaceCurrent() {
		return nil, ErrStale
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return nil, ErrAccount
	}
	if op == "terminal_withdraw" && q.Trust {
		return struct{}{}, c.withdrawTerminals()
	}
	j := c.terminals.jobs[q.Job.ID]
	if op == "terminal_output" && j == nil {
		for _, past := range c.terminals.recent {
			if past.row().ID == q.Job.ID {
				j = past
				break
			}
		}
	}
	if j == nil || q.Job.Session != j.row().Session {
		return nil, ErrTerminalGone
	}
	if op == "terminal_output" {
		return j.snapshot(maxTerminalBytes), nil
	}
	if op != "terminal_signal" || !q.Trust || q.Choice != "kill" && q.Choice != "release" {
		return nil, ErrDenied
	}
	if e = j.terminate("stopped"); e != nil {
		return nil, e
	}
	if q.Choice == "release" {
		c.terminals.release(q.Job.ID)
	}
	return j.row(), nil
}

// With c.mu held, stop only client-owned commands and fence all new
// approvals. Output is retained for the operator while the session exists.
func (c *Conn) withdrawTerminals() error {
	if g := c.mcpTools["run_command"]; g != nil {
		g.cancel()
	}
	c.features.Terminal = false
	c.terminals.stop()
	for key, cb := range c.incoming {
		if cb.decision != nil && cb.decision.command != nil {
			if e := c.cancelCallback(key); e != nil {
				return e
			}
		}
	}
	return nil
}

// A separate item cancellation does not stop a session or settle a prompt.
func (m *Manager) cancelLiveItem(ctx context.Context, r *run, q localRequest, actor string) (any, error) {
	if e := ctx.Err(); e != nil {
		return nil, e
	}
	m.mu.Lock()
	owner, e := m.viewer(q.Viewer, actor)
	if e != nil || owner != r || r.writer != q.Viewer.Lease || r.closedSession || r.blocked || !r.workspaceCurrent() {
		m.mu.Unlock()
		return nil, ErrStale
	}
	c := r.process.conn
	pending, e := c.beginItem(q.Job)
	m.mu.Unlock()
	if e != nil {
		return nil, e
	}
	bounded, stop := context.WithTimeout(ctx, 25*time.Second)
	defer stop()
	reply, e := pending.await(bounded)
	if e != nil || reply.Kind() != '{' {
		if e == nil {
			return nil, ErrProtocol
		}
		return nil, e
	}
	return struct{}{}, nil
}
