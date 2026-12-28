package acp

import (
	"bytes"
	"context"
	"encoding/json/v2"
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"gemini-server/pkg/devicelink"
	"github.com/google/uuid"
)

func linkPortal(t *testing.T) *devicelink.Portal {
	t.Helper()
	p, e := devicelink.OpenPortal(t.Context(), filepath.Join(t.TempDir(), "device-link"), uuid.NewString(), "127.0.0.1:39487")
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(p.Close)
	if p.Runtime.Status().Bound {
		t.Fatal("review started an IP listener")
	}
	return p
}
func TestLinkedPromptIdentityAndFeed(t *testing.T) {
	l := host(t)
	v := workSession(t, l, "primary", PreviewOnly, false)
	portal := linkPortal(t)
	share, e := l.m.publishConversation(portal.Runtime, v, l.a.Actor, LinkAction{Slot: 1, Read: true, Write: true, Handoff: "approved excerpt"})
	if e != nil {
		t.Fatal(e)
	}
	defer share.withdraw()
	if !share.holdWriter(true) || share.holdWriter(true) {
		t.Fatal("competing writer")
	}
	if !errors.Is(l.m.submit(v, "local", "second", "wrong"), ErrConflict) {
		t.Fatal("writer not reserved")
	}
	remote := devicelink.LinkRequest{Peer: "device-one", Revision: "revision", Generation: "generation", Nonce: "operation", Op: devicelink.PromptConversation, Payload: encode(linkedUpdate{Conversation: share.ID, Text: "hello"})}
	action := remote
	action.Payload = encode(map[string]string{"conversation": share.ID, "text": "hello", "method": "session/delete"})
	if _, e := share.apply(action); e == nil {
		t.Fatal("unknown remote field")
	}
	action.Payload = encode(linkedUpdate{Conversation: "other", Text: "hello"})
	if _, e := share.apply(action); e == nil {
		t.Fatal("wrong conversation")
	}
	if _, e := share.apply(remote); e != nil {
		t.Fatal("send", e)
	}
	deadline := time.Now().Add(5 * time.Second)
	for {
		msg, e := share.apply(devicelink.LinkRequest{Op: devicelink.ObserveConversation, Payload: encode(linkedUpdate{Conversation: share.ID})})
		if e != nil {
			t.Fatal(e)
		}
		var page linkedPage
		if json.Unmarshal(msg, &page) != nil {
			t.Fatal("page")
		}
		if !page.Running {
			for _, key := range []string{"raw-only", "private-only", "sensitive-only", "hidden-value", "env-private", v.Secret, l.a.Workspace} {
				if bytes.Contains(msg, []byte(key)) {
					t.Fatal("private data in view")
				}
			}
			if !bytes.Contains(msg, []byte("Public result primary")) || !bytes.Contains(msg, []byte("hello")) {
				t.Fatal("public text missing")
			}
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("turn stalled")
		}
		time.Sleep(10 * time.Millisecond)
	}
	if _, e := share.apply(remote); e == nil {
		t.Fatal("duplicate effect")
	}
	if !share.holdWriter(false) {
		t.Fatal("writer")
	}
	result, e := share.apply(devicelink.LinkRequest{Op: devicelink.ExportConversation, Payload: encode(linkedUpdate{Conversation: share.ID})})
	if e != nil || !bytes.Contains(result, []byte("approved excerpt")) || bytes.Contains(result, []byte("Public result")) {
		t.Fatal("unexpected handoff")
	}
	share.withdraw()
	if _, e = share.apply(remote); e == nil {
		t.Fatal("stale session")
	}
	if e = l.m.submit(v, "local", "local", "normal"); e != nil {
		t.Fatal("local ownership lost", e)
	}
}

func TestLinkedDecisionExactScopeAndStop(t *testing.T) {
	l := host(t)
	v := workSession(t, l, "primary", Stable, false)
	if e := l.m.submit(v, l.a.Actor, "a", "ask"); e != nil {
		t.Fatal(e)
	}
	wait := func() Decision {
		deadline := time.Now().Add(5 * time.Second)
		for time.Now().Before(deadline) {
			inbox, e := l.m.decisions(v, l.a.Actor)
			if e == nil && len(inbox.Pending) == 1 {
				return inbox.Pending[0]
			}
			time.Sleep(5 * time.Millisecond)
		}
		t.Fatal("missing decision")
		return Decision{}
	}
	d := wait()
	portal := linkPortal(t)
	share, e := l.m.publishConversation(portal.Runtime, v, l.a.Actor, LinkAction{Slot: 2, Ticket: d.Ticket, Stop: true})
	if e != nil {
		t.Fatal(e)
	}
	defer share.withdraw()
	data, e := share.describe(devicelink.DecideConversation)
	if e != nil || bytes.Contains(data, []byte(d.Proof)) || bytes.Contains(data, []byte(v.Secret)) || !bytes.Contains(data, []byte("Worker question")) {
		t.Fatal("decision projection", e)
	}
	request := devicelink.LinkRequest{Op: devicelink.DecideConversation, Payload: encode(linkedUpdate{Conversation: share.ID, Choice: "ok"})}
	if _, e := share.apply(request); e != nil {
		t.Fatal(e)
	}
	if _, e := share.apply(request); e == nil {
		t.Fatal("repeated decision")
	}
	if _, e := share.describe(devicelink.DecideConversation); e == nil {
		t.Fatal("old approval visible")
	}
	until := time.Now().Add(3 * time.Second)
	for {
		state, _ := l.m.receipt(v, l.a.Actor, "a")
		if state == "end_turn" {
			break
		}
		if time.Now().After(until) {
			t.Fatal("receipt")
		}
		time.Sleep(5 * time.Millisecond)
	}
	if e = l.m.submit(v, l.a.Actor, "b", "ask"); e != nil {
		t.Fatal(e)
	}
	d2 := wait()
	if d.Ticket == d2.Ticket {
		t.Fatal("recycled")
	}
	if _, e := share.apply(request); e == nil {
		t.Fatal("retargeted decision")
	}
	request.Op = devicelink.StopConversation
	request.Payload = encode(linkedUpdate{Conversation: share.ID})
	if _, e := share.apply(request); e == nil {
		t.Fatal("retargeted stop")
	}
	if e := l.m.cancelTurn(v, l.a.Actor, "b"); e != nil {
		t.Fatal(e)
	}
}

func TestLinkedPageBoundsAndSplitCredentials(t *testing.T) {
	b := publicFeed{revision: 1, mask: &workCapture{root: "root"}}
	for _, s := range []string{"api", "_key=pri", "vate"} {
		b.observe(Event{Kind: "notification", Method: "session/update", Params: encode(map[string]any{"sessionId": "root", "update": map[string]any{"sessionUpdate": "agent_message_chunk", "content": map[string]any{"type": "text", "text": s}}})})
	}
	if len(b.rows) != 0 {
		t.Fatal("exposed before filtering")
	}
	b.flush()
	if bytes.Contains(encode(b.rows), []byte("private")) {
		t.Fatal("split secret")
	}
	for range 300 {
		b.add("agent", "", strings.Repeat("a", 1200), false)
	}
	p := b.page("chat", linkedUpdate{Cursor: 1}, false)
	if !p.Gap || !p.More || !p.Trimmed || len(encode(p)) > 14<<10 {
		t.Fatal("missing page reset")
	}
	p = b.page("chat", linkedUpdate{Cursor: p.Cursor, Revision: p.Revision}, false)
	if p.Gap {
		t.Fatal("stable cursor lost")
	}
	p = b.page("chat", linkedUpdate{Cursor: p.Cursor, Revision: p.Revision + 1}, false)
	if !p.Gap {
		t.Fatal("wrong revision")
	}
}

func TestACPOperatorLimitsAndWithdrawal(t *testing.T) {
	if runtime.GOOS != "linux" {
		t.Skip("Linux operator")
	}
	home := t.TempDir()
	t.Setenv("HOME", home)
	work := filepath.Join(home, "work")
	path := filepath.Join(home, "test-operator-bridge")
	raw, e := os.ReadFile(os.Args[0])
	if e != nil || os.WriteFile(path, raw, 0700) != nil || os.Mkdir(work, 0700) != nil {
		t.Fatal("program")
	}
	portal := linkPortal(t)
	operator := NewOperator(home, path, []devicelink.WorkspaceRoot{{Path: work, Write: true}}, portal.Runtime)
	defer operator.Close()
	var out bytes.Buffer
	if e := operator.Command("review 2 1", &out); e == nil {
		t.Fatal("unlisted root")
	}
	if e := operator.Command("review 1 1", &out); e != nil {
		t.Fatal(e)
	}
	if e := operator.Command("start bad", &out); e == nil {
		t.Fatal("unreviewed start")
	}
	if e := operator.Command("start "+operator.preview.ID, &out); e != nil {
		t.Fatal("start", e)
	}
	for _, cmd := range []string{"status", "pending", "share 1 read write", "withdraw", "stop"} {
		if e := operator.Command(cmd, &out); e != nil {
			t.Fatal(cmd, e)
		}
	}
	if bytes.Contains(out.Bytes(), []byte("Authorization")) {
		t.Fatal("leaked header")
	}
}

func TestACPLocalOnlyPassive(t *testing.T) {
	root := t.TempDir()
	local := NewLocal(root, "1", true)
	defer local.Close()
	if _, e := local.operate(context.Background(), "inspect", localRequest{}); e != nil {
		t.Fatal(e)
	}
	if local.manager != nil || local.link.portal != nil {
		t.Fatal("inspect created an owner")
	}
	if _, e := os.Stat(local.cfg.State); !os.IsNotExist(e) {
		t.Fatal("state created")
	}
}
