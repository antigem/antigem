package install

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

func TestTermuxUsesOnlyReviewedArchiveAndHostInterpreter(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("Android paths")
	}
	parent, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	prefix := filepath.Join(parent, "usr")
	if err := os.MkdirAll(filepath.Join(prefix, "bin"), 0700); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PREFIX", prefix)
	program := filepath.Join(prefix, "bin", "node")
	if err := os.WriteFile(program, []byte("test interpreter"), 0700); err != nil {
		t.Fatal(err)
	}
	source := Source{
		ID: "gemini", Origin: publicRegistry, Key: "catalog/gemini", Kind: "binary", Target: "termux-node",
		Command: "./package/bundle/gemini.js", Version: "0.74.1",
		URL:    "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.74.1.tgz",
		Digest: "12d15ca4ec5e94022ef7a82ea18328beb3c785d3cdb5fc1c42504f84bf2ae412",
	}
	for _, change := range []func(*Source){
		func(s *Source) { s.Origin = "https://example.org/private" },
		func(s *Source) { s.Preview = true },
		func(s *Source) { s.ID = "other" },
		func(s *Source) { s.Command = "./package/start.sh" },
		func(s *Source) { s.URL += "?changed" },
		func(s *Source) { s.Version = "0.74.2" },
		func(s *Source) { s.Target = "termux-bun" },
		func(s *Source) { s.Digest = hexSum(nil) },
	} {
		changed := source
		change(&changed)
		if termuxBinary(changed) {
			t.Fatal("accepted another distribution")
		}
	}
	ctx := context.Background()
	store := New(t.TempDir())
	store.target = termuxTarget
	dir := t.TempDir()
	plan, err := store.proposal(ctx, dir, Request{Profile: "trial", Source: &source, Runtime: "/another/program"})
	if err != nil || plan.Runtime == nil || plan.Runtime.Path != program {
		t.Fatalf("unexpected runtime %v: %v", plan.Runtime, err)
	}
	entry := filepath.Join(plan.Destination, plan.Entry)
	if err := os.MkdirAll(filepath.Dir(entry), 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(entry, []byte("inert"), 0600); err != nil {
		t.Fatal(err)
	}
	stamp, err := tree(ctx, plan.Destination)
	if err != nil {
		t.Fatal(err)
	}
	v := Version{Plan: plan, State: "staged", Program: program, EntryPath: plan.Entry, Prefix: []string{entry}, Stamp: stamp}
	if err := v.verify(ctx); err != nil {
		t.Fatal(err)
	}
	v.Prefix = []string{"--eval", "unreviewed"}
	if err := v.verify(ctx); !errors.Is(err, ErrIntegrity) {
		t.Fatalf("accepted changed prefix: %v", err)
	}
	v.Prefix = []string{entry}
	if err := os.WriteFile(program, []byte("replacement"), 0700); err != nil {
		t.Fatal(err)
	}
	if err := v.verify(ctx); !errors.Is(err, ErrIntegrity) {
		t.Fatalf("accepted changed interpreter: %v", err)
	}
}
