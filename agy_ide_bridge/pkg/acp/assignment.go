package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/v2"
	"errors"
	"strconv"
	"strings"
	"time"
)

var ErrAssignment = errors.New("assignment requires a dedicated worker")
var ErrWorkspaceConflict = errors.New("assignment requires a separate workspace")

type AssignmentRequest struct {
	Consumer     string   `json:"consumer,omitempty"`
	Worker       Viewer   `json:"worker,omitzero"`
	Task         string   `json:"task,omitempty"`
	Criteria     string   `json:"criteria,omitempty"`
	Context      string   `json:"context,omitempty"`
	Group        string   `json:"group,omitempty"`
	Policy       string   `json:"policy,omitempty"`
	Evidence     bool     `json:"evidence,omitempty"`
	Detail       bool     `json:"detail,omitempty"`
	Continuation bool     `json:"continuation,omitempty"`
	ID           string   `json:"id,omitempty"`
	IDs          []string `json:"ids,omitempty"`
	Receipt      string   `json:"receipt,omitempty"`
}
type AssignmentPreview struct {
	ID           string `json:"id"`
	Review       string `json:"review"`
	Expires      int64  `json:"expires"`
	Parent       string `json:"parent"`
	Worker       string `json:"worker"`
	Host         string `json:"host"`
	Profile      string `json:"profile"`
	Account      string `json:"account"`
	Directory    string `json:"workspace"`
	Model        string `json:"model"`
	Prompt       string `json:"prompt"`
	Policy       string `json:"policy"`
	Group        string `json:"group"`
	Evidence     bool   `json:"evidence"`
	Detail       bool   `json:"detail"`
	Continuation bool   `json:"continuation"`
}
type assignmentPlan struct {
	preview        AssignmentPreview
	owner          reportOwner
	parent, worker Viewer
	revision       uint64
}
type assignmentRun struct {
	owner         reportOwner
	record        assignmentRecord
	share, detail bool
	outcome       string
	done          chan struct{}
}

func (m *Manager) reportOwner(v Viewer, actor, consumer string) (reportOwner, error) {
	r, e := m.accountOwner(v, actor)
	if e != nil {
		return reportOwner{}, e
	}
	principal, e := m.filePrincipal(r, r.grant.Workspace)
	if e != nil {
		return reportOwner{}, e
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if r.session == "" || r.closedSession || r.assignment != nil || !validID(consumer) {
		return reportOwner{}, ErrDenied
	}
	return reportOwner{scope: hashKey(principal, strconv.FormatUint(r.grant.Revision, 10), r.session, consumer),
		chat: r.chat, consumer: consumer, resumed: r.grant.Purpose == "history"}, nil
}

// Called under m.mu. No child identity, agent-controlled session string or
// display label is accepted in place of either writer lease.
func (m *Manager) assignmentPair(parent, worker Viewer, actor string) (*run, *run, error) {
	p, e := m.viewer(parent, actor)
	if e != nil {
		return nil, nil, e
	}
	w, e := m.viewer(worker, actor)
	if e != nil {
		return nil, nil, e
	}
	if p == w || p.writer != parent.Lease || w.writer != worker.Lease || !p.grant.Write || !w.grant.Write || p.assignment != nil ||
		p.session == "" || p.closedSession || p.management || p.blocked || !p.workspaceCurrent() || p.profile.spec.Settings == nil ||
		!p.profile.spec.Settings.Policies["delegate"] || p.process.conn.accountView().Blocked {
		return nil, nil, ErrDenied
	}
	// The worker must still be private before saving a report or installing
	// a capture. A send-time writer check alone would consume a denied job.
	if w.shared != nil || w.remoteWriter.Load() || w.assignment != nil || w.contextSent || w.management || w.closedSession || w.blocked || w.turn != "" || !w.workspaceCurrent() ||
		w.session == "" || w.grant.Purpose == "history" || w.process.conn.accountView().Blocked {
		return nil, nil, ErrAssignment
	}
	for _, job := range m.jobs {
		if job.assignment != nil && job.assignment.record.Origin == w.chat {
			return nil, nil, ErrAssignment
		}
	}
	c := w.process.conn
	c.mu.Lock()
	blocked := c.err != nil || len(c.incoming) > 0 || len(c.branches) > 0 || c.terminals.running() || c.controls.view.Held || c.stage != nil
	c.mu.Unlock()
	if blocked {
		return nil, nil, ErrAssignment
	}
	// Client-side writes and command execution need an isolated reviewed
	// workspace. An external program can still have ambient OS authority.
	if w.assignmentWrites() {
		for _, job := range m.jobs {
			if job == w {
				continue
			}
			for _, a := range append([]string{w.grant.Workspace}, w.roots()...) {
				for _, b := range append([]string{job.grant.Workspace}, job.roots()...) {
					if within(a, b) || within(b, a) {
						return nil, nil, ErrWorkspaceConflict
					}
				}
			}
		}
	}
	return p, w, nil
}

func (w *run) assignmentWrites() bool {
	if w.profile.spec.Features.FilesWrite || w.profile.spec.Features.Terminal {
		return true
	}
	for _, g := range w.mcp.grants {
		if g.spec.app != "session_status" && g.spec.app != "read_text_file" {
			return true
		}
	}
	return false
}

func (m *Manager) prepareAssignment(parent Viewer, actor string, owner reportOwner, q AssignmentRequest) (AssignmentPreview, error) {
	var out AssignmentPreview
	if q.Policy != "notify" && q.Policy != "background" && q.Policy != "wait" || q.Continuation && q.Policy != "background" ||
		q.Group != "" && !mcpName.MatchString(q.Group) || strings.TrimSpace(q.Task) == "" || !authText(q.Task, 32768) ||
		!authText(q.Criteria, 8192) || !authText(q.Context, 65536) || secretPattern.MatchString(q.Task+q.Criteria+q.Context) {
		return out, ErrDenied
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	p, w, e := m.assignmentPair(parent, q.Worker, actor)
	if e != nil {
		return out, e
	}
	prompt := q.Task
	if q.Criteria != "" {
		prompt += "\n\nAcceptance criteria\n" + q.Criteria
	}
	if q.Context != "" {
		prompt += "\n\nApproved context\n" + q.Context
	}
	out = AssignmentPreview{ID: rand.Text(), Review: rand.Text(), Expires: time.Now().Add(90 * time.Second).UnixMilli(),
		Host: m.journal.host, Parent: p.chat, Worker: w.chat, Profile: w.grant.Profile, Account: w.grant.Account, Directory: w.grant.Workspace,
		Prompt: prompt, Policy: q.Policy, Group: q.Group, Detail: q.Detail, Evidence: q.Evidence, Continuation: q.Continuation}
	if w.profile.spec.Settings != nil {
		out.Model = w.profile.spec.Settings.Model
	}
	conn := w.process.conn
	conn.mu.Lock()
	defer conn.mu.Unlock()
	for _, setting := range conn.controls.view.Options {
		if setting.Category == "model" || setting.ID == "model" {
			var current string
			if json.Unmarshal(setting.Value, &current) == nil && validID(current) {
				out.Model = current
			}
		}
	}
	w.assignmentPlan = &assignmentPlan{out, owner, parent, q.Worker, conn.controls.view.Revision}
	return out, nil
}

func (m *Manager) ensureReports() error {
	if m.reports == nil {
		db, e := openReports(m.cfg.State)
		if e != nil {
			return e
		}
		m.reports = db
	}
	return nil
}

func (m *Manager) beginAssignment(parent, worker Viewer, actor, review string, owner reportOwner) (AssignmentReport, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	_, w, e := m.assignmentPair(parent, worker, actor)
	if e != nil {
		return AssignmentReport{}, e
	}
	plan := w.assignmentPlan
	if plan == nil || plan.owner != owner || plan.parent != parent || plan.worker != worker || plan.preview.Review != review ||
		plan.preview.Expires <= time.Now().UnixMilli() {
		return AssignmentReport{}, ErrStale
	}
	w.assignmentPlan = nil
	w.process.conn.mu.Lock()
	valid := plan.revision == w.process.conn.controls.view.Revision
	w.process.conn.mu.Unlock()
	if !valid {
		return AssignmentReport{}, ErrStale
	}
	if e = m.ensureReports(); e != nil {
		return AssignmentReport{}, e
	}
	a := plan.preview
	report := AssignmentReport{ID: a.ID, Group: a.Group, Worker: w.chat, Profile: w.grant.Profile, Policy: a.Policy,
		Continuation: a.Continuation, Created: time.Now().UnixMilli(), Stage: "running"}
	job := &assignmentRun{owner: owner, record: assignmentRecord{Report: report, Origin: owner.chat, Consumer: owner.consumer},
		share: a.Evidence, detail: a.Detail, done: make(chan struct{})}
	if e = m.reports.save(owner, job.record); e != nil {
		return AssignmentReport{}, e
	}
	c := w.process.conn
	c.mu.Lock()
	c.capture = newWorkCapture(w)
	c.capture.revision = plan.revision
	c.mu.Unlock()
	w.assignment = job
	if err := m.submitLocked(worker, actor, report.ID, a.Prompt, nil, job, nil); err != nil {
		job.outcome = "unsent"
		c.mu.Lock()
		m.projectReport(w, job, c, true)
		c.mu.Unlock()
		return job.record.Report, err
	}
	m.all.Go(func() { m.observeAssignment(w, job) })
	return report, nil
}

// Parent and connection locks are held. Only the owner's first prompt can
// settle this assignment. An unknown effect requires explicit intervention.
func (m *Manager) projectReport(r *run, job *assignmentRun, c *Conn, partial bool) error {
	if job.record.Report.Stage == "ready" {
		return nil
	}
	rec := c.capture.project(c, r, job.record, job.share, job.detail)
	row := &rec.Report
	disconnected := c.err != nil || r.ctx.Err() != nil || c.auth.blocked
	if !partial && !disconnected && job.outcome == "" {
		return nil
	}
	if !partial && !disconnected && (row.Pending > 0 || row.Background > 0) && job.outcome != "unconfirmed" {
		if job.record.Report.Stage == "waiting" {
			return nil
		}
		row.Stage = "waiting"
	} else {
		row.Stage = "ready"
		row.Outcome = job.outcome
		if row.Outcome == "" {
			row.Outcome = "unconfirmed"
		}
		row.Finished = time.Now().UnixMilli()
		row.Partial = partial || disconnected || row.Outcome != "end_turn" || row.Background > 0 || row.Pending > 0
		row.Uncertain = row.Uncertain || disconnected || row.Outcome == "unconfirmed" || partial
	}
	if e := m.reports.update(rec); e != nil {
		return e
	}
	job.record = rec
	if row.Stage == "ready" {
		close(job.done)
		// Keep a complete, bounded delivery copy only in the report store.
		c.capture = nil
	}
	for _, parent := range m.jobs {
		if parent.chat != rec.Origin || parent == r || parent.process == nil {
			continue
		}
		channel := parent.process.conn
		channel.mu.Lock()
		if channel.err == nil && !channel.auth.blocked {
			channel.emit(Event{Kind: "assignment_" + row.Stage, Params: encode(map[string]string{"id": row.ID})})
		}
		channel.mu.Unlock()
	}
	return nil
}
func (m *Manager) observeAssignment(r *run, job *assignmentRun) {
	c := r.process.conn
	for {
		m.mu.Lock()
		c.mu.Lock()
		signal := c.log.signal
		e := m.projectReport(r, job, c, false)
		final := job.record.Report.Stage == "ready"
		c.mu.Unlock()
		m.mu.Unlock()
		if final {
			return
		}
		if e != nil {
			// Storage failure leaves the existing durable hold for recovery.
			if r.ctx.Err() != nil {
				return
			}
			select {
			case <-r.ctx.Done():
				return
			case <-time.After(time.Second):
			}
			continue
		}
		select {
		case <-job.done:
			return
		case <-r.ctx.Done():
		case <-c.done:
		case <-signal:
		}
	}
}

func (m *Manager) assignmentWorker(id string, o reportOwner) *run {
	for _, w := range m.jobs {
		if a := w.assignment; a != nil && a.record.Report.ID == id && a.owner.scope == o.scope && o.permitted(a.record) {
			return w
		}
	}
	return nil
}

func (m *Manager) reportActive(rec assignmentRecord, o reportOwner) assignmentRecord {
	if rec.Report.Stage != "running" && rec.Report.Stage != "waiting" {
		return rec
	}
	if worker := m.assignmentWorker(rec.Report.ID, o); worker != nil {
		c := worker.process.conn
		c.mu.Lock()
		defer c.mu.Unlock()
		if c.capture != nil {
			return c.capture.project(c, worker, rec, worker.assignment.share, worker.assignment.detail)
		}
	}
	return rec
}

func (m *Manager) assignmentRead(ctx context.Context, q localRequest, actor string, o reportOwner, wait bool) (AssignmentReport, error) {
	bounded, stop := context.WithTimeout(ctx, 22*time.Second)
	defer stop()
	for {
		m.mu.Lock()
		parent, e := m.viewer(q.Viewer, actor)
		if e != nil || parent.writer != q.Viewer.Lease || parent.closedSession || !parent.workspaceCurrent() || parent.process.conn.accountView().Blocked {
			m.mu.Unlock()
			return AssignmentReport{}, ErrStale
		}
		s := m.reports
		rec, e := s.get(o, q.Assignment.ID)
		if e != nil {
			m.mu.Unlock()
			return AssignmentReport{}, e
		}
		signal := s.signal
		if !wait || bounded.Err() != nil || rec.Report.Stage != "running" && rec.Report.Stage != "waiting" {
			out := m.reportActive(rec, o)
			m.mu.Unlock()
			return out.Report, nil
		}
		m.mu.Unlock()
		select {
		case <-parent.ctx.Done():
			return AssignmentReport{}, ErrStale
		case <-bounded.Done():
			if ctx.Err() != nil {
				return AssignmentReport{}, ctx.Err()
			}
		case <-signal:
		}
	}
}

// The consumer comes from an authenticated host adapter, never the worker,
// its callback, or a caller-provided JSON field. Local UI uses "app".
func (m *Manager) assignmentOperation(ctx context.Context, op string, q localRequest, actor, consumer string) (any, error) {
	// Only the authenticated application adapter can partition its own
	// namespace. A nested tool or a linked peer cannot nominate a caller.
	if q.Assignment.Consumer != "" {
		if actor != localActor || consumer != "app" || len(q.Assignment.Consumer) != 64 || !mcpName.MatchString(q.Assignment.Consumer) {
			return nil, ErrDenied
		}
		consumer = hashKey("caller", q.Assignment.Consumer)
	}
	o, e := m.reportOwner(q.Viewer, actor, consumer)
	if e != nil {
		return nil, e
	}
	a := q.Assignment
	switch op {
	case "assignment_review":
		return m.prepareAssignment(q.Viewer, actor, o, a)
	case "assignment_start":
		if !q.Trust {
			return nil, ErrDenied
		}
		return m.beginAssignment(q.Viewer, a.Worker, actor, q.Review, o)
	}
	m.mu.Lock()
	if e = m.ensureReports(); e != nil {
		m.mu.Unlock()
		return nil, e
	}
	if op == "assignment_get" || op == "assignment_wait" {
		m.mu.Unlock()
		return m.assignmentRead(ctx, q, actor, o, op == "assignment_wait")
	}
	defer m.mu.Unlock()
	parent, e := m.viewer(q.Viewer, actor)
	if e != nil || parent.writer != q.Viewer.Lease || parent.closedSession || !parent.workspaceCurrent() || parent.process.conn.accountView().Blocked {
		return nil, ErrStale
	}
	switch op {
	case "assignment_list":
		out, e := m.reports.list(o, a.Group)
		return map[string]any{"reports": out}, e
	case "assignment_detail":
		if !q.Trust {
			return nil, ErrDenied
		}
		rec, e := m.reports.get(o, a.ID)
		if e != nil {
			return nil, e
		}
		if !rec.Report.HasDetail {
			return nil, ErrDenied
		}
		return map[string]any{"messages": rec.Detail}, nil
	case "assignment_claim", "assignment_ack":
		if op == "assignment_ack" && a.Receipt == "" || op == "assignment_claim" && a.Receipt != "" {
			return nil, ErrDenied
		}
		if op == "assignment_claim" {
			c := parent.process.conn
			c.mu.Lock()
			held := len(c.incoming) > 0 || c.terminals.running() || c.auth.blocked || len(c.parentFollowup) > 0
			if c.activity != nil {
				if b := c.activity.nodes[parent.session]; b != nil {
					held = held || b.State != "idle" || len(b.Background) > 0
				}
			}
			c.mu.Unlock()
			if parent.management || parent.blocked || parent.turn != "" || held || parent.process.conn.branchWork() {
				return nil, ErrConflict
			}
		}
		return m.reports.deliver(o, a.IDs, q.Nonce, a.Receipt, q.Trust)
	case "assignment_interrupt", "assignment_partial":
		if !q.Trust {
			return nil, ErrDenied
		}
		w := m.assignmentWorker(a.ID, o)
		if w == nil || w.assignment.record.Report.Stage == "ready" {
			return nil, ErrStale
		}
		c := w.process.conn
		if op == "assignment_partial" {
			if w.assignment.record.Report.Stage != "waiting" {
				return nil, ErrConflict
			}
			c.mu.Lock()
			defer c.mu.Unlock()
			if e = m.projectReport(w, w.assignment, c, true); e != nil {
				return nil, e
			}
			return w.assignment.record.Report, nil
		}
		// Stop the dedicated worker only. Detaching an HTTP wait never
		// enters this path. A lost stop result stays explicitly unconfirmed.
		if w.turn != "" {
			worker := Viewer{Binding: Binding{Chat: w.chat, Generation: c.generation, Secret: w.secret}, Lease: w.writer}
			nonce := w.turn
			m.mu.Unlock()
			e := m.cancelTurn(worker, actor, nonce)
			m.mu.Lock()
			return struct{}{}, e
		}
		w.cancel()
		return struct{}{}, nil
	}
	return nil, ErrDenied
}
