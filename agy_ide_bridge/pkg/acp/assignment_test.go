package acp

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func workSession(t *testing.T, l *hostLab, name string, pref Preference, write bool) Viewer {
	t.Helper()
	grant, spec := l.a, l.spec
	grant.Profile = name
	grant.Fingerprint = "model-" + name
	grant.Purpose = "chat"
	spec.Preference = pref
	spec.Profile = name
	spec.Env = map[string]string{"WORKER_ID": name, "API_TOKEN": "env-private"}
	spec.Features = ClientFeatures{Children: true, FilesWrite: write}
	spec.Args = []string{"--acp-work-peer"}
	spec.Settings = &ProfileReport{Fingerprint: grant.Fingerprint, Policies: map[string]bool{"delegate": true, "children": true}}
	proposal, e := l.m.Review(grant, "local-"+name, spec)
	if e != nil {
		t.Fatal(e)
	}
	binding, _, e := l.m.Start(t.Context(), grant, proposal.ID, true)
	if e != nil {
		t.Fatal(e)
	}
	v, e := l.m.Attach(binding, grant.Actor)
	if e != nil {
		t.Fatal(e)
	}
	if _, _, e = l.m.initialAccount(t.Context(), v, grant); e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.createSession(t.Context(), v, grant); e != nil {
		t.Fatal(e)
	}
	return v
}
func taskRequest(parent, worker Viewer, task string) localRequest {
	return localRequest{Viewer: parent, Trust: true, Assignment: AssignmentRequest{Worker: worker, Task: task, Criteria: "summarize", Policy: "background", Group: "group", Evidence: true, Detail: true, Continuation: true}}
}
func runAssignment(t *testing.T, l *hostLab, op string, q localRequest) any {
	t.Helper()
	value, e := l.m.assignmentOperation(t.Context(), "assignment_"+op, q, l.a.Actor, "app")
	if e != nil {
		t.Fatalf("%s: %v", op, e)
	}
	return value
}
func startAssignment(t *testing.T, l *hostLab, parent, worker Viewer, task string) localRequest {
	t.Helper()
	q := taskRequest(parent, worker, task)
	proposal := runAssignment(t, l, "review", q).(AssignmentPreview)
	q.Review = proposal.Review
	assignment := runAssignment(t, l, "start", q).(AssignmentReport)
	q.Assignment.ID = assignment.ID
	return q
}
func TestAssignmentFiveCompletionsAndReceipts(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "parent", PreviewOnly, false)
	pending := []localRequest{}
	for i := 0; i < 5; i++ {
		worker := workSession(t, l, fmt.Sprintf("worker%d", i), Preference(i%2+1), false)
		q := taskRequest(parent, worker, "slow task")
		plan := runAssignment(t, l, "review", q).(AssignmentPreview)
		if !strings.Contains(plan.Prompt, "summarize") || plan.Worker == plan.Parent {
			t.Fatal("wrong plan")
		}
		q.Review = plan.Review
		q.Assignment.ID = plan.ID
		pending = append(pending, q)
	}
	var wg sync.WaitGroup
	for _, q := range pending {
		wg.Go(func() {
			_, e := l.m.assignmentOperation(t.Context(), "assignment_start", q, "local", "app")
			if e != nil {
				t.Error("start", e)
			}
		})
	}
	wg.Wait()
	if t.Failed() {
		return
	}
	batch := localRequest{Viewer: parent, Nonce: "one-group"}
	for i, q := range pending {
		r := runAssignment(t, l, "wait", q).(AssignmentReport)
		if r.Stage != "ready" || r.Outcome != "end_turn" || r.Partial || r.Profile != fmt.Sprintf("worker%d", i) || !strings.Contains(r.Text, r.Profile) || !r.HasDetail {
			t.Fatal("wrong result", r)
		}
		if strings.Contains(r.Text, "Progress") || !strings.Contains(r.Text, "[redacted]") {
			t.Fatal("unfiltered text")
		}
		if len(r.Evidence) != 1 || r.Evidence[0].Source != "worker" || r.Evidence[0].Kind != "tool" {
			t.Fatal("fabricated test evidence", r.Evidence)
		}
		detail := string(encode(runAssignment(t, l, "detail", q)))
		if !strings.Contains(detail, "Progress") {
			t.Fatal("detail missing")
		}
		for _, forbidden := range []string{"raw-only", "private-only", "hidden-value", "slow task", "sensitive-only", "env-private"} {
			if strings.Contains(detail+string(encode(r)), forbidden) {
				t.Fatal("private data escaped")
			}
		}
		if _, e := l.m.assignmentOperation(t.Context(), "assignment_get", q, "local", "other"); e == nil {
			t.Fatal("foreign consumer")
		}
		if _, e := l.m.assignmentOperation(t.Context(), "assignment_start", q, "local", "app"); e == nil {
			t.Fatal("duplicate")
		}
		if e := l.m.submit(q.Assignment.Worker, "local", "second", "please"); !errors.Is(e, ErrAssignment) {
			t.Fatal("worker reused", e)
		}
		batch.Assignment.IDs = append(batch.Assignment.IDs, r.ID)
	}
	first := runAssignment(t, l, "claim", batch).(ReportDelivery)
	if len(first.Reports) != 5 || first.Receipt == "" || !first.Continuation {
		t.Fatal("not grouped")
	}
	recovered := runAssignment(t, l, "claim", batch).(ReportDelivery)
	if recovered.Receipt != first.Receipt || recovered.Continuation {
		t.Fatal("lost acknowledgment scheduled second turn")
	}
	second := batch
	second.Nonce = "competing"
	if _, e := l.m.assignmentOperation(t.Context(), "assignment_claim", second, "local", "app"); e == nil {
		t.Fatal("two consumers")
	}
	batch.Assignment.Receipt = first.Receipt
	runAssignment(t, l, "ack", batch)
	runAssignment(t, l, "ack", batch)
	for _, q := range pending {
		if runAssignment(t, l, "get", q).(AssignmentReport).Stage != "delivered" {
			t.Fatal("ack not durable")
		}
	}
	r, e := l.m.accountOwner(parent, "local")
	if e != nil || r.contextSent {
		t.Fatal("parent prompt was fabricated")
	}
	events, e := r.process.conn.Next(t.Context(), Cursor{Generation: parent.Generation}, 128)
	if e != nil {
		t.Fatal(e)
	}
	completed := map[string]bool{}
	for _, e := range events {
		if e.Kind == "assignment_ready" {
			completed[string(e.Params)] = true
		}
	}
	if len(completed) != 5 {
		t.Fatal("missing result notifications", len(completed))
	}
}
func TestAssignmentBackgroundAndInterruption(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "parent", Stable, false)
	w := workSession(t, l, "worker", PreviewOnly, false)
	task := startAssignment(t, l, parent, w, "background")
	end := time.Now().Add(4 * time.Second)
	for runAssignment(t, l, "get", task).(AssignmentReport).Stage != "waiting" {
		if time.Now().After(end) {
			t.Fatal("background not held")
		}
		time.Sleep(10 * time.Millisecond)
	}
	short, stop := context.WithTimeout(t.Context(), 20*time.Millisecond)
	defer stop()
	if _, e := l.m.assignmentOperation(short, "assignment_wait", task, "local", "app"); !errors.Is(e, context.DeadlineExceeded) {
		t.Fatal("wait cancel", e)
	}
	v, e := l.m.terminalOperation(t.Context(), "terminal_jobs", localRequest{Viewer: w}, "local")
	if e != nil {
		t.Fatal(e)
	}
	var item LiveItem
	for _, row := range v.(TerminalList).Items {
		if row.ID == "delay" {
			item = row
		}
	}
	if item.Token == "" {
		t.Fatal("missing cancel")
	}
	if _, e = l.m.terminalOperation(t.Context(), "item_cancel", localRequest{Viewer: w, Trust: true, Job: TerminalAction{ID: item.ID, Kind: item.Kind, Session: item.Session, Review: item.Token}}, "local"); e != nil {
		t.Fatal(e)
	}
	report := runAssignment(t, l, "wait", task).(AssignmentReport)
	if report.Stage != "ready" || report.Background != 0 {
		t.Fatal("never settled", report)
	}
	w2 := workSession(t, l, "worker2", Stable, false)
	q := startAssignment(t, l, parent, w2, "hold")
	runAssignment(t, l, "interrupt", q)
	stopped := runAssignment(t, l, "wait", q).(AssignmentReport)
	if stopped.Outcome != "cancelled" || !stopped.Partial {
		t.Fatal("cancel not confirmed", stopped)
	}
	q.Assignment.IDs = []string{stopped.ID}
	q.Trust = false
	q.Nonce = "no-auto"
	if _, e = l.m.assignmentOperation(t.Context(), "assignment_claim", q, "local", "app"); e == nil {
		t.Fatal("automatic transfer of partial report")
	}
}
func TestAssignmentParentRecoveryAndPartial(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "parent", PreviewOnly, false)
	w := workSession(t, l, "worker", PreviewOnly, false)
	q := startAssignment(t, l, parent, w, "background")
	if e := l.m.Detach(parent, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	if _, e := l.m.assignmentOperation(t.Context(), "assignment_get", q, "local", "app"); e == nil {
		t.Fatal("detached read")
	}
	restored, e := l.m.Attach(parent.Binding, "local")
	if e != nil {
		t.Fatal(e)
	}
	q.Viewer = restored
	end := time.Now().Add(5 * time.Second)
	for runAssignment(t, l, "get", q).(AssignmentReport).Stage != "waiting" {
		if time.Now().After(end) {
			t.Fatal("background")
		}
		time.Sleep(10 * time.Millisecond)
	}
	partial := runAssignment(t, l, "partial", q).(AssignmentReport)
	if !partial.Partial || !partial.Uncertain || partial.Background < 1 {
		t.Fatal("partial not identified")
	}
	if _, e := l.m.assignmentOperation(t.Context(), "assignment_partial", q, "local", "app"); e == nil {
		t.Fatal("second completion")
	}
	another := workSession(t, l, "other-parent", Stable, false)
	other := q
	other.Viewer = another
	if _, e := l.m.assignmentOperation(t.Context(), "assignment_get", other, "local", "app"); e == nil {
		t.Fatal("unrelated parent")
	}
	writer := workSession(t, l, "writer", Stable, true)
	if _, e := l.m.assignmentOperation(t.Context(), "assignment_review", taskRequest(restored, writer, "edit"), "local", "app"); !errors.Is(e, ErrWorkspaceConflict) {
		t.Fatal("conflicting writer", e)
	}
}

func TestAssignmentRecoveryStore(t *testing.T) {
	state := t.TempDir()
	store, e := openReports(state)
	if e != nil {
		t.Fatal(e)
	}
	o := reportOwner{scope: "original", chat: "parent", consumer: "app"}
	if e = store.save(o, assignmentRecord{Origin: o.chat, Consumer: o.consumer, Report: AssignmentReport{ID: "work", Stage: "running", Policy: "notify"}}); e != nil {
		t.Fatal(e)
	}
	store.close()
	store, e = openReports(state)
	if e != nil {
		t.Fatal(e)
	}
	defer store.close()
	info, e := os.Stat(filepath.Join(state, "assignments.db"))
	if e != nil || info.Mode().Perm()&0077 != 0 {
		t.Fatal("public report")
	}
	r, e := store.get(o, "work")
	if e != nil || !r.Report.Uncertain || !r.Report.Partial || r.Report.Stage != "ready" {
		t.Fatal("crash recovery", r, e)
	}
	next := o
	next.chat = "new"
	if _, e := store.get(next, "work"); e == nil {
		t.Fatal("fresh chat inherited report")
	}
	next.resumed = true
	if _, e = store.get(next, "work"); e != nil {
		t.Fatal("verified resume", e)
	}
	if _, e = store.deliver(o, []string{"work"}, "n", "", false); e == nil {
		t.Fatal("automatic transfer")
	}
	first, e := store.deliver(o, []string{"work"}, "n", "", true)
	if e != nil || first.Continuation || bytes.Contains(encode(first), []byte("original")) {
		t.Fatal("manual return", e)
	}
}

func TestAssignmentBackgroundFollowupAndBounds(t *testing.T) {
	l := host(t)
	p := workSession(t, l, "parent", PreviewOnly, false)
	for i, task := range []string{"follow", "large", "empty", "follow"} {
		w := workSession(t, l, fmt.Sprintf("s%d", i), Preference(i%2+1), false)
		q := startAssignment(t, l, p, w, task)
		out := runAssignment(t, l, "wait", q).(AssignmentReport)
		if strings.Contains(out.Text, "autonomous") || out.Outcome != "end_turn" {
			t.Fatal("foreign completion")
		}
		if task == "large" && (!out.Truncated || len(out.Text) != maxReportText) {
			t.Fatal("wrong bound", len(out.Text))
		}
		if task == "empty" && out.Text != "" {
			t.Fatal("fabricated output")
		}
	}
	list := runAssignment(t, l, "list", localRequest{Viewer: p}).(map[string]any)["reports"].([]AssignmentReport)
	if len(list) != 4 {
		t.Fatal("duplicate delivery", len(list))
	}
}
func TestAssignmentApprovalRemainsOnDedicatedWorker(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "root", Stable, false)
	worker := workSession(t, l, "specialist", Stable, false)
	q := startAssignment(t, l, parent, worker, "ask")
	until := time.Now().Add(5 * time.Second)
	for {
		b, e := l.m.decisions(worker, "local")
		if e != nil {
			t.Fatal(e)
		}
		if len(b.Pending) == 1 {
			d := b.Pending[0]
			p, e := l.m.decisions(parent, "local")
			if e != nil || len(p.Pending) != 0 {
				t.Fatal("worker approval escaped")
			}
			reply := DecisionReply{Proof: d.Proof, Action: "select", Option: "ok"}
			if _, e := l.m.resolveDecision(parent, "local", d.Ticket, reply); e == nil {
				t.Fatal("parent selected worker option")
			}
			if _, e := l.m.resolveDecision(worker, "local", d.Ticket, reply); e != nil {
				t.Fatal(e)
			}
			break
		}
		if time.Now().After(until) {
			t.Fatal("worker decision never arrived")
		}
		time.Sleep(10 * time.Millisecond)
	}
	if runAssignment(t, l, "wait", q).(AssignmentReport).Text != "After decision" {
		t.Fatal("no result")
	}
}

func TestAssignmentReviewTracksModelAndCredentials(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "primary", PreviewOnly, false)
	worker := workSession(t, l, "worker", Stable, false)
	w, e := l.m.accountOwner(worker, "local")
	if e != nil {
		t.Fatal(e)
	}
	c := w.process.conn
	c.mu.Lock()
	c.controls.view.Options = []Setting{{ID: "model", Category: "model", Value: encode("previous")}}
	c.mu.Unlock()
	q := taskRequest(parent, worker, "review")
	preview := runAssignment(t, l, "review", q).(AssignmentPreview)
	if preview.Model != "previous" {
		t.Fatal("wrong model on preview")
	}
	q.Review = preview.Review
	c.mu.Lock()
	c.controls.view.Options[0].Value = encode("changed")
	c.controls.view.Revision++
	c.mu.Unlock()
	if _, e = l.m.assignmentOperation(t.Context(), "assignment_start", q, "local", "app"); !errors.Is(e, ErrStale) {
		t.Fatal("stale model", e)
	}
	capture := newWorkCapture(w)
	if strings.Contains(capture.public("env-private and token=private", 500), "private") {
		t.Fatal("secret in report")
	}
}

func TestAssignmentReservesWritableWorkspace(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "parent", Stable, false)
	sandbox := filepath.Join(filepath.Dir(l.a.Workspace), "separate")
	if e := os.Mkdir(sandbox, 0700); e != nil {
		t.Fatal(e)
	}
	l.a.Workspace = sandbox
	l.spec.Workspace = sandbox
	worker := workSession(t, l, "worker", Stable, true)
	q := startAssignment(t, l, parent, worker, "hold")
	next, e := l.m.Review(l.a, "competing", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	if _, _, e = l.m.Start(t.Context(), l.a, next.ID, true); !errors.Is(e, ErrWorkspaceConflict) {
		t.Fatal("new writer shared an isolated root", e)
	}
	runAssignment(t, l, "interrupt", q)
	if runAssignment(t, l, "wait", q).(AssignmentReport).Outcome != "cancelled" {
		t.Fatal("worker not stopped")
	}
}

func TestLinkedWorkerDoesNotConsumePendingAssignment(t *testing.T) {
	l := host(t)
	parent := workSession(t, l, "parent", PreviewOnly, false)
	worker := workSession(t, l, "prospective", Stable, false)
	request := taskRequest(parent, worker, "private assignment")
	plan := runAssignment(t, l, "review", request).(AssignmentPreview)
	request.Review = plan.Review
	portal := linkPortal(t)
	share, err := l.m.publishConversation(portal.Runtime, worker, l.a.Actor, LinkAction{Slot: 1, Read: true, Write: true})
	if err != nil {
		t.Fatal(err)
	}
	defer share.withdraw()
	if !share.holdWriter(true) {
		t.Fatal("unable to grant viewer")
	}
	if _, err = l.m.assignmentOperation(t.Context(), "assignment_start", request, l.a.Actor, "app"); err == nil {
		t.Fatal("started despite competing writer")
	}
	l.m.mu.Lock()
	w := l.m.jobs[worker.Chat]
	changed := w.assignment != nil || w.contextSent || w.turn != "" || w.assignmentPlan != nil
	l.m.mu.Unlock()
	if changed {
		t.Fatal("denied start consumed the worker")
	}
	request.Assignment.ID = plan.ID
	if _, e := l.m.receipt(worker, l.a.Actor, plan.ID); !errors.Is(e, ErrStale) {
		t.Fatal("denied start reserved a submission", e)
	}
	if _, err = l.m.assignmentOperation(t.Context(), "assignment_get", request, l.a.Actor, "app"); !errors.Is(err, ErrStale) {
		t.Fatal("denied start recorded a report", err)
	}
	if !share.holdWriter(false) {
		t.Fatal("withdraw writer")
	}
	if _, err = l.m.assignmentOperation(t.Context(), "assignment_review", request, l.a.Actor, "app"); err == nil {
		t.Fatal("shared viewer improperly accepted as a private worker")
	}
	share.withdraw()
	if _, err = l.m.assignmentOperation(t.Context(), "assignment_start", request, l.a.Actor, "app"); err == nil {
		t.Fatal("review survived sharing")
	}
	newer := startAssignment(t, l, parent, worker, "public task")
	result := runAssignment(t, l, "wait", newer).(AssignmentReport)
	if result.Text != "Public answer by prospective" || result.ID == plan.ID {
		t.Fatal("fresh review did not recover the original worker")
	}
}
