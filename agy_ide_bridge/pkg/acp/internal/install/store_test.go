package install

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json/v2"
	"errors"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"gemini-server/pkg/acp/internal/rollout"
)

func setup(t *testing.T) (*Store, Request) {
	t.Helper()
	data := []byte("\x7fELFstub")
	store := New(t.TempDir())
	store.target = "linux-x86_64"
	store.space = func(string) uint64 { return 3 << 30 }
	store.get = func(*http.Request) (*http.Response, error) {
		return &http.Response{Body: io.NopCloser(bytes.NewReader(data)), StatusCode: 200, ContentLength: int64(len(data))}, nil
	}
	return store, Request{Profile: "mine", Source: &Source{ID: "test", Key: "abc/test", Version: "1.0.0", Kind: "binary",
		Origin: "local/test", Target: store.target, URL: "https://example.org/release", Digest: hexSum(data), Command: "./bin/tool"}}
}
func do(t *testing.T, s *Store, op string, q Request) State {
	t.Helper()
	v, err := s.Do(t.Context(), "install_"+op, q, true)
	if err != nil {
		t.Fatalf("%s: %v", op, err)
	}
	return v.(State)
}

func stage(t *testing.T, s *Store, q Request) Version {
	t.Helper()
	list := do(t, s, "preview", q).Versions
	q.Build = list[len(list)-1].Build
	do(t, s, "acquire", q)
	return do(t, s, "stage", q).Versions[len(list)-1]
}

func TestActivationRecoveryAndLeases(t *testing.T) {
	s, q := setup(t)
	ctx := t.Context()
	a := stage(t, s, q)
	q.Build = a.Build
	if _, e := s.Do(ctx, "install_activate", q, true); !errors.Is(e, ErrStale) {
		t.Fatal("untested candidate", e)
	}
	if _, e := s.Do(ctx, "install_stage", q, false); !errors.Is(e, ErrPolicy) {
		t.Fatal("no grant", e)
	}
	if _, _, e := s.Lease(ctx, q.Profile, a.Build, true); !errors.Is(e, ErrStale) {
		t.Fatal("unactivated chat", e)
	}
	if e := s.MarkTested(ctx, q.Profile, a.Build, hexSum([]byte("passed"))); e != nil {
		t.Fatal(e)
	}
	do(t, s, "activate", q)
	_, live, e := s.Lease(ctx, q.Profile, a.Build, true)
	if e != nil {
		t.Fatal(e)
	}
	defer live.Close()
	q.Source.Version = "1.1.0"
	b := stage(t, s, q)
	q.Build = b.Build
	s2 := New(filepath.Dir(s.base))
	s2.target = s.target
	if state := do(t, s2, "state", q); state.Active != a.Build || state.Versions[1].State != "staged" {
		t.Fatal("restart lost pending version")
	}
	if e := s.MarkTested(ctx, q.Profile, b.Build, hexSum([]byte("passed"))); e != nil {
		t.Fatal(e)
	}
	for range 3 {
		if do(t, s, "state", q).Active != a.Build {
			t.Fatal("activation was implicit")
		}
	}
	if do(t, s2, "activate", q).Previous != a.Build {
		t.Fatal("restore lost")
	}
	q.Build = a.Build
	if _, e = s2.Do(ctx, "install_remove", q, true); !errors.Is(e, ErrBusy) {
		t.Fatal("live version removed", e)
	}
	if do(t, s, "rollback", q).Active != a.Build {
		t.Fatal("failed rollback")
	}
	q.Build = b.Build
	if e := os.WriteFile(b.Program, []byte("changed"), 0700); e != nil {
		t.Fatal(e)
	}
	if _, e = s.Do(ctx, "install_verify", q, true); !errors.Is(e, ErrIntegrity) {
		t.Fatal("mutation", e)
	}
	if _, e = s.Do(ctx, "install_rollback", q, true); !errors.Is(e, ErrIntegrity) {
		t.Fatal("broken rollback", e)
	}
	s.remove = func(string) error { return errors.New("locked") }
	if _, e = s.Do(ctx, "install_remove", q, true); !errors.Is(e, ErrBusy) {
		t.Fatal("locked removal", e)
	}
	if do(t, s2, "state", q).Versions[1].State != "removing" {
		t.Fatal("lost journal")
	}
	if len(do(t, s2, "remove", q).Versions) != 1 {
		t.Fatal("cannot finish removal")
	}
	q.Build = a.Build
	do(t, s, "disable", q)
	if _, e = s.Do(ctx, "install_remove", q, true); !errors.Is(e, ErrBusy) {
		t.Fatal("lease lost")
	}
	live.Close()
	if len(do(t, s2, "remove", q).Versions) != 0 {
		t.Fatal("cleanup")
	}
}

func TestCancellationAndOwnership(t *testing.T) {
	s, q := setup(t)
	ctx := t.Context()
	program := filepath.Join(t.TempDir(), "external")
	if os.WriteFile(program, []byte("existing"), 0700) != nil {
		t.Fatal("setup")
	}
	probe, err := s.Do(ctx, "install_locate", Request{Profile: "mine", Program: program}, false)
	if err != nil || probe.(*Program).Digest != hexSum([]byte("existing")) {
		t.Fatal("locator", err)
	}
	for _, bad := range []string{"", "latest", "x.y.z"} {
		q.Source.Version = bad
		if _, err := s.Do(ctx, "install_preview", q, false); err == nil {
			t.Fatal("unpinned source")
		}
	}
	q.Source.Version = "1.0.0"
	q.Source.Target = "linux-x86_64-musl"
	if _, err := s.Do(ctx, "install_preview", q, false); !errors.Is(err, ErrPolicy) {
		t.Fatal("host mismatch", err)
	}
	q.Source.Target = s.target
	q.Build = do(t, s, "preview", q).Versions[0].Build
	started := make(chan struct{})
	s.get = func(req *http.Request) (*http.Response, error) {
		close(started)
		<-req.Context().Done()
		return nil, req.Context().Err()
	}
	done := make(chan error, 1)
	go func() { _, e := s.Do(ctx, "install_acquire", q, true); done <- e }()
	<-started
	if _, err = s.Do(ctx, "install_acquire", q, true); !errors.Is(err, ErrBusy) {
		t.Fatal("double acquire", err)
	}
	if _, err = s.Do(ctx, "install_cancel", q, true); err != nil {
		t.Fatal(err)
	}
	if err = <-done; err == nil {
		t.Fatal("continued")
	}
	if state := do(t, s, "state", q); state.Active != "" || state.Versions[0].State != "acquiring" {
		t.Fatal("incorrect journal")
	}
	do(t, s, "remove", q)
	q.Build = program
	if _, e := s.Do(ctx, "install_remove", q, true); !errors.Is(e, ErrStale) {
		t.Fatal("unmanaged removal", e)
	}
	if !verifiedFile(ctx, program, hexSum([]byte("existing"))) {
		t.Fatal("unmanaged file lost")
	}
}

func fakeManager(t *testing.T, kind string, script bool) runner {
	t.Helper()
	return func(ctx context.Context, dir string, env []string, program string, args []string) error {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		for _, v := range env {
			if strings.Contains(v, "CANARY") {
				t.Fatal("credential inherited")
			}
		}
		if kind == "npx" {
			if !slices.Contains(args, "--ignore-scripts") || !slices.Contains(args, "--no-bin-links") {
				t.Fatal("scripts not disabled")
			}
			if slices.Contains(args, "--package-lock-only") {
				entry := map[string]any{"version": "1.0.0", "resolved": "https://registry.npmjs.org/agent/-/agent.tgz",
					"integrity": "sha512-" + base64.StdEncoding.EncodeToString(make([]byte, 64)), "hasInstallScript": script}
				raw, _ := json.Marshal(map[string]any{"lockfileVersion": 3, "packages": map[string]any{"": map[string]any{}, "node_modules/@scope/pkg": entry}})
				return os.WriteFile(filepath.Join(dir, "package-lock.json"), raw, 0600)
			}
			if !slices.Contains(args, "ci") {
				t.Fatal("not locked ci")
			}
			path := filepath.Join(dir, "node_modules", "@scope", "pkg")
			if e := os.MkdirAll(path, 0700); e != nil {
				return e
			}
			if e := os.WriteFile(filepath.Join(path, "package.json"), []byte(`{"name":"@scope/pkg","version":"1.0.0","bin":{"runner":"index.js"}}`), 0600); e != nil {
				return e
			}
			return os.WriteFile(filepath.Join(path, "index.js"), []byte("/* inert */"), 0600)
		}
		if !slices.Contains(args, "--no-build") || !slices.Contains(args, "--no-python-downloads") {
			t.Fatal("implicit builds allowed")
		}
		if slices.Contains(args, "compile") {
			if !slices.Contains(args, "--generate-hashes") {
				t.Fatal("missing digest")
			}
			line := "pkg==1.0.0 \\\n    --hash=sha256:" + strings.Repeat("0", 64) + "\n"
			return os.WriteFile(filepath.Join(dir, "requirements.txt"), []byte(line), 0600)
		}
		if !slices.Contains(args, "--require-hashes") || !slices.Contains(args, "copy") {
			t.Fatal("no integrity")
		}
		dist := filepath.Join(dir, "pkg-1.0.0.dist-info")
		if e := os.MkdirAll(dist, 0700); e != nil {
			return e
		}
		if e := os.WriteFile(filepath.Join(dist, "METADATA"), []byte("Name: pkg\nVersion: 1.0.0\n"), 0600); e != nil {
			return e
		}
		if e := os.WriteFile(filepath.Join(dist, "entry_points.txt"), []byte("[console_scripts]\nagent = example:main\n"), 0600); e != nil {
			return e
		}
		return os.WriteFile(filepath.Join(dir, "example.py"), []byte("def main():\n    print('synthetic console')\n"), 0600)
	}
}

func TestPackageLocksAndIsolation(t *testing.T) {
	t.Setenv("NPM_TOKEN", "CANARY")
	t.Setenv("UV_INDEX_URL", "CANARY")
	for _, kind := range []string{"npx", "uvx"} {
		s, q := setup(t)
		q.Manager = filepath.Join(t.TempDir(), "tool")
		q.Runtime = filepath.Join(t.TempDir(), "runtime")
		for _, name := range []string{q.Manager, q.Runtime} {
			if os.WriteFile(name, []byte("tool"), 0700) != nil {
				t.Fatal("setup")
			}
		}
		q.Source.Kind = kind
		q.Source.Package = map[string]string{"npx": "@scope/pkg@1.0.0", "uvx": "pkg[feature]==1.0.0"}[kind]
		s.run = fakeManager(t, kind, false)
		v := stage(t, s, q)
		if v.Program != q.Runtime || len(v.Prefix) == 0 || v.Packages != 1 {
			t.Fatal("not staged")
		}
		if err := v.verify(t.Context()); err != nil {
			t.Fatal(err)
		}
		if os.WriteFile(v.Prefix[len(v.Prefix)-1], []byte("drift"), 0600) != nil {
			t.Fatal("write")
		}
		if !errors.Is(v.verify(t.Context()), ErrIntegrity) {
			t.Fatal("dependency drift")
		}
		q.Build = do(t, s, "preview", q).Versions[1].Build
		v = do(t, s, "acquire", q).Versions[1]
		lock := "package-lock.json"
		if kind == "uvx" {
			lock = "requirements.txt"
		}
		if os.WriteFile(filepath.Join(filepath.Dir(v.Destination), "resolve", lock), []byte("changed"), 0600) != nil {
			t.Fatal("write")
		}
		if _, err := s.Do(t.Context(), "install_stage", q, true); !errors.Is(err, ErrIntegrity) {
			t.Fatal("lock mutation", err)
		}
		q.Source.Package = "pkg@latest"
		if _, err := s.Do(t.Context(), "install_preview", q, true); !errors.Is(err, ErrPolicy) {
			t.Fatal("mutable selector", err)
		}
		if kind == "npx" {
			s.run = fakeManager(t, kind, true)
			q.Source.Package = "@scope/pkg@1.0.0"
			q.Build = do(t, s, "preview", q).Versions[2].Build
			if _, err := s.Do(t.Context(), "install_acquire", q, true); err == nil {
				t.Fatal("untrusted package script")
			}
		}
	}
}

func TestFailedIntegrityPreservesActive(t *testing.T) {
	s, q := setup(t)
	v := stage(t, s, q)
	if e := s.MarkTested(t.Context(), q.Profile, v.Build, hexSum(nil)); e != nil {
		t.Fatal(e)
	}
	q.Build = v.Build
	do(t, s, "activate", q)
	q.Source.Digest = strings.Repeat("a", 64)
	q.Build = do(t, s, "preview", q).Versions[1].Build
	if _, e := s.Do(t.Context(), "install_acquire", q, true); !errors.Is(e, ErrIntegrity) {
		t.Fatal(e)
	}
	s.space = func(string) uint64 { return 100 }
	if _, e := s.Do(t.Context(), "install_acquire", q, true); !errors.Is(e, ErrSpace) {
		t.Fatal(e)
	}
	if do(t, s, "state", q).Active != v.Build {
		t.Fatal("active replaced")
	}
}

func TestPythonMetadataSelection(t *testing.T) {
	python, e := exec.LookPath("python3")
	if e != nil {
		t.Skip("requires Python 3.8+")
	}
	dir := t.TempDir()
	manager := fakeManager(t, "uvx", false)
	if e := manager(t.Context(), dir, nil, "", []string{"--no-build", "--no-python-downloads", "--require-hashes", "copy"}); e != nil {
		t.Fatal(e)
	}
	entries := filepath.Join(dir, "pkg-1.0.0.dist-info", "entry_points.txt")
	if os.WriteFile(entries, []byte("[console_scripts]\na = fake:absent\nb = example:main\n"), 0600) != nil {
		t.Fatal("write")
	}
	v := Version{Plan: Plan{Destination: dir}}
	if !errors.Is(v.pythonLauncher("pkg", "1.0.0"), ErrRuntime) {
		t.Fatal("guessed between ambiguous commands")
	}
	v.Entry = "b"
	if err := v.pythonLauncher("pkg", "1.0.0"); err != nil {
		t.Fatal(err)
	}
	cmd := exec.CommandContext(t.Context(), python, v.Prefix...)
	cmd.Dir = t.TempDir()
	cmd.Env = []string{}
	o, err := cmd.Output()
	if err != nil || strings.TrimSpace(string(o)) != "synthetic console" {
		t.Fatal("isolated Python launcher", err)
	}
}

func TestStoredReleaseHoldPreservesRollbackAndRemoval(t *testing.T) {
	s, q := setup(t)
	ctx := t.Context()
	first := stage(t, s, q)
	q.Build = first.Build
	if e := s.MarkTested(ctx, q.Profile, first.Build, hexSum([]byte("ok"))); e != nil {
		t.Fatal(e)
	}
	do(t, s, "activate", q)
	_, lease, e := s.Lease(ctx, q.Profile, first.Build, true)
	if e != nil {
		t.Fatal(e)
	}
	defer lease.Close()
	q.Source.Version = "1.2.0"
	second := stage(t, s, q)
	q.Build = second.Build
	if e := s.MarkTested(ctx, q.Profile, second.Build, hexSum([]byte("ok"))); e != nil {
		t.Fatal(e)
	}
	do(t, s, "activate", q)
	q.Source.Version = "1.3.0"
	staged := do(t, s, "preview", q).Versions[2]
	t.Setenv("ANTIGEM_ACP_HOLD", `[{"operation":"all","origin":"local/test","id":"test","version":"1.2.0"},{"operation":"install","origin":"local/test","id":"test","version":"1.3.0"}]`)
	if _, _, e := s.Lease(ctx, q.Profile, second.Build, true); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("held active launch", e)
	}
	if _, _, e := s.Lease(ctx, q.Profile, second.Build, false); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("held test", e)
	}
	if _, e := s.Do(ctx, "install_preview", q, false); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("held preview", e)
	}
	q.Source.Version = "unrelated"
	q.Build = staged.Build
	if _, e := s.Do(ctx, "install_acquire", q, true); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("supplied metadata replaced the reviewed source", e)
	}
	if state := do(t, s, "state", q); state.Active != second.Build || state.Versions[2].State != "review" {
		t.Fatal("hold mutated the manifest")
	}
	q.Build = first.Build
	if state := do(t, s, "rollback", q); state.Active != first.Build {
		t.Fatal("good rollback blocked")
	}
	q.Build = second.Build
	if _, e := s.Do(ctx, "install_activate", q, true); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("held activation", e)
	}
	if _, e := s.Do(ctx, "install_rollback", q, true); !errors.Is(e, rollout.ErrHeld) {
		t.Fatal("held rollback target", e)
	}
	do(t, s, "remove", q)
	q.Build = first.Build
	t.Setenv("ANTIGEM_ACP_HOLD", `[{"operation":"all"}]`)
	do(t, s, "disable", q)
	if _, e := s.Do(ctx, "install_remove", q, true); !errors.Is(e, ErrBusy) {
		t.Fatal("live lease lost", e)
	}
	lease.Close()
	do(t, s, "remove", q)
}
