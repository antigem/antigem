package acp

import (
	"context"
	"encoding/json/v2"
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"testing"

	"gemini-server/pkg/acp/internal/install"
)

// Replay an entire upgrade through the actual app service and a private copy
// of the Go test fixture. This never starts a vendor or a package manager.
func TestInstallAndRunWithLiveUpgrade(t *testing.T) {
	base, e := filepath.EvalSymlinks(t.TempDir())
	if e != nil {
		t.Fatal(e)
	}
	s := NewLocal(base, "test", true)
	defer s.Close()
	ctx := context.Background()
	exe, e := os.Executable()
	if e != nil {
		t.Fatal(e)
	}
	program, e := filepath.EvalSymlinks(exe)
	if e != nil {
		t.Fatal(e)
	}
	fi, e := os.Stat(program)
	if e != nil {
		t.Fatal(e)
	}
	digest, e := fingerprint(program, fi)
	if e != nil {
		t.Fatal(e)
	}
	work := filepath.Join(base, "project")
	if os.Mkdir(work, 0700) != nil {
		t.Fatal("work")
	}
	target := "linux-" + map[string]string{"amd64": "x86_64", "arm64": "aarch64"}[runtime.GOARCH]
	const profile = "my-profile"
	apply := func(op string, q localRequest, dst any) {
		t.Helper()
		res, e := s.operate(ctx, op, q)
		if e != nil {
			t.Fatal(op, e)
		}
		if dst != nil {
			if e = json.Unmarshal(encode(res), dst); e != nil {
				t.Fatal(op, e)
			}
		}
	}
	create := func(release string) (install.Version, localRequest) {
		t.Helper()
		q := localRequest{Trust: true, Installation: &install.Request{Profile: profile, Project: work, Local: program, Source: &install.Source{
			Key: "local/fixture", ID: "fixture", Origin: "local/operator", Version: release, Kind: "binary", Target: target,
			Command: "agent", URL: "https://example.invalid/agent", Digest: digest,
		}}}
		var state install.State
		apply("install_preview", q, &state)
		q.Installation.Build = state.Versions[len(state.Versions)-1].Build
		apply("install_acquire", q, &state)
		apply("install_stage", q, &state)
		v := state.Versions[len(state.Versions)-1]
		d := localRequest{Trust: true, Chat: "test/" + release, Input: &ProfileInput{ID: profile, Revision: 1, Project: work, Document: encode(map[string]any{
			"formatVersion": 1, "runtime": "binary", "label": "Managed", "program": v.Program, "managed": v.Build, "args": []string{"--acp-fixture"},
		})}}
		var report ProfileReport
		apply("profile_preflight", d, &report)
		if len(report.Issues) > 0 {
			t.Fatal(report.Issues)
		}
		d.Fingerprint = report.Fingerprint
		var review Review
		apply("profile_review", d, &review)
		d.Review = review.ID
		if _, err := s.operate(ctx, "profile_start", d); err == nil {
			t.Fatal("used test grant")
		}
		apply("profile_test", d, nil)
		if _, err := s.operate(ctx, "profile_chat_review", d); err == nil {
			t.Fatal("ran without activation")
		}
		apply("install_activate", q, &state)
		if state.Active != v.Build {
			t.Fatal("inactive")
		}
		return v, d
	}
	old, first := create("1.0.0")
	first.Chat = "chat-first"
	var approval Review
	apply("profile_chat_review", first, &approval)
	first.Review = approval.ID
	if _, err := s.operate(ctx, "profile_test", first); !errors.Is(err, ErrDenied) {
		t.Fatal("reused chat grant", err)
	}
	var start struct {
		Viewer  Viewer `json:"viewer"`
		Session string `json:"session"`
	}
	apply("profile_start", first, &start)
	if start.Session == "" {
		t.Fatal("no live chat")
	}
	newer, _ := create("1.1.0")
	cfg := localRequest{Trust: true, Installation: &install.Request{Profile: profile, Build: old.Build}}
	if _, err := s.operate(ctx, "install_remove", cfg); !errors.Is(err, install.ErrBusy) {
		t.Fatal("lost live lease", err)
	}
	apply("heartbeat", localRequest{Viewer: start.Viewer}, nil)
	apply("install_rollback", cfg, nil)
	apply("heartbeat", localRequest{Viewer: start.Viewer}, nil)
	apply("stop", localRequest{Viewer: start.Viewer}, nil)
	cfg.Installation.Build = newer.Build
	apply("install_remove", cfg, nil)
	if _, e = os.Stat(program); e != nil {
		t.Fatal("external executable removed")
	}
}
