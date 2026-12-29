package acp

import (
	"errors"
	"testing"

	"gemini-server/pkg/acp/internal/rollout"
)

func TestAdmissionHoldInvalidatesReviewWithoutStoppingLiveChat(t *testing.T) {
	l := host(t)
	current := l.start()
	plan, e := l.m.Review(l.a, "new", l.spec)
	if e != nil {
		t.Fatal(e)
	}
	t.Setenv("ANTIGEM_ACP_HOLD", `[{"operation":"launch","transport":"stdio","profile":"test"}]`)
	if _, _, e := l.m.Start(t.Context(), l.a, plan.ID, true); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("review crossed hold", e)
	}
	if _, e := l.m.Review(l.a, "new", l.spec); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("admission held", e)
	}
	if _, e := l.m.Snapshot(current, l.a.Actor); e != nil {
		t.Fatal("existing viewer lost", e)
	}
	if e := l.m.Stop(t.Context(), current.Binding, l.a.Actor); e != nil {
		t.Fatal("stop unavailable", e)
	}
	t.Setenv("ANTIGEM_ACP_HOLD", "")
	if _, _, e := l.m.Start(t.Context(), l.a, plan.ID, true); !errors.Is(e, ErrDenied) {
		t.Fatal("old review revived", e)
	}
	if _, e := l.m.Review(l.a, "new", l.spec); e != nil {
		t.Fatal("new review unavailable", e)
	}
}

func TestPreflightHoldsOnlyAffectedRelease(t *testing.T) {
	l := host(t)
	local := NewLocal(l.a.Workspace+"-host", "test", true)
	defer local.Close()
	t.Setenv("ANTIGEM_ACP_HOLD", `[{"operation":"launch","origin":"local/test","id":"demo","version":"2"}]`)
	for _, version := range []string{"1", "2"} {
		q := localRequest{Input: &ProfileInput{ID: "manual", Revision: 1, Project: l.a.Workspace, Document: encode(map[string]any{
			"formatVersion": 1, "label": "Test", "program": l.spec.Program, "args": []string{"--acp-fixture"},
			"source":      map[string]any{"origin": "local/test", "id": "demo", "version": version, "unknown": "inert"},
			"environment": map[string]any{"set": map[string]string{"ANTIGEM_ACP_HOLD": "[]"}},
		})}}
		data, e := local.profileAction(t.Context(), "profile_preflight", q)
		if e != nil {
			t.Fatal(e)
		}
		report := data.(ProfileReport)
		if version == "2" {
			if report.Fingerprint != "" || len(report.Issues) != 1 || report.Issues[0].Code != "release_held" {
				t.Fatal(report.Issues)
			}
		} else if len(report.Issues) != 0 || report.Fingerprint == "" {
			t.Fatal("different release denied", report.Issues)
		}
	}
}

func TestHoldStopsSeparateLoginLaunch(t *testing.T) {
	l, v, state := authHarness(t, Stable, false)
	old, e := l.m.reviewTerminal(v, l.a.Actor, "terminal", state.Epoch)
	if e != nil {
		t.Fatal(e)
	}
	t.Setenv("ANTIGEM_ACP_HOLD", `[{"operation":"launch"}]`)
	if e = l.m.startTerminal(v, l.a.Actor, old.ID); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("review crossed hold", e)
	}
	if _, e = l.m.reviewTerminal(v, l.a.Actor, "terminal", state.Epoch); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("unexpected second review", e)
	}
	view, e := l.m.accountView(v, l.a.Actor)
	if e != nil || view.Terminal != nil || view.Busy {
		t.Fatal("login started", e)
	}
	t.Setenv("ANTIGEM_ACP_HOLD", "")
	if e = l.m.startTerminal(v, l.a.Actor, old.ID); !errors.Is(e, ErrStale) {
		t.Fatal("hold removal restored consent", e)
	}
}
