package install

import (
	"context"
	"crypto/rand"
	"debug/elf"
	"encoding/hex"
	"encoding/json/v2"
	"errors"
	"io"
	"io/fs"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/acp/internal/rollout"
)

type Source struct {
	Key       string `json:"key"`
	ID        string `json:"id"`
	Origin    string `json:"origin"`
	Preview   bool   `json:"preview"`
	Version   string `json:"version"`
	Kind      string `json:"kind"`
	Target    string `json:"target,omitempty"`
	URL       string `json:"archive,omitempty"`
	Digest    string `json:"sha256,omitempty"`
	Command   string `json:"command,omitempty"`
	Package   string `json:"package,omitempty"`
	Adapter   string `json:"adapter,omitempty"`
	Terms     string `json:"terms,omitempty"`
	License   string `json:"license,omitempty"`
	Status    string `json:"status,omitempty"`
	Publisher string `json:"publisher,omitempty"`
}

func (s Source) releaseIdentity() rollout.Release {
	return rollout.Release{Origin: s.Origin, ID: s.ID, Version: s.Version}
}

type Request struct {
	Profile string  `json:"profile"`
	Project string  `json:"project,omitempty"`
	Build   string  `json:"build,omitempty"`
	Local   string  `json:"local,omitempty"`
	Program string  `json:"program,omitempty"`
	Manager string  `json:"manager,omitempty"`
	Runtime string  `json:"runtime,omitempty"`
	Entry   string  `json:"entry,omitempty"`
	Source  *Source `json:"source,omitzero"`
}

type Program struct {
	Path   string `json:"path"`
	Digest string `json:"digest"`
	Bytes  int64  `json:"bytes"`
}

type Plan struct {
	Profile     string   `json:"profile"`
	Build       string   `json:"build"`
	Local       string   `json:"local,omitempty"`
	Target      string   `json:"target"`
	Destination string   `json:"destination"`
	Source      Source   `json:"source"`
	Manager     *Program `json:"manager,omitzero"`
	Runtime     *Program `json:"runtime,omitzero"`
	Entry       string   `json:"entry,omitempty"`
	Free        uint64   `json:"free"`
	Expires     int64    `json:"expires"`
}

type Version struct {
	Plan
	State     string    `json:"state"`
	Lock      string    `json:"lock,omitempty"`
	Packages  int       `json:"packages,omitempty"`
	Stamp     treeStamp `json:"stamp"`
	EntryPath string    `json:"entryPath,omitempty"`
	Program   string    `json:"program,omitempty"`
	Prefix    []string  `json:"prefix,omitempty"`
	Tested    string    `json:"tested,omitempty"`
}

type State struct {
	Schema   int       `json:"schema"`
	Active   string    `json:"active,omitempty"`
	Previous string    `json:"previous,omitempty"`
	Versions []Version `json:"versions"`
}

type Store struct {
	base   string
	target string
	get    downloader
	space  func(string) uint64
	run    runner
	remove func(string) error
	mu     sync.Mutex
	work   map[string]context.CancelFunc
}

func New(base string) *Store {
	return &Store{base: filepath.Join(base, "managed"), target: platform(), get: request, space: free, run: runLocal,
		remove: os.RemoveAll, work: map[string]context.CancelFunc{}}
}
func platform() string {
	cpu := map[string]string{"arm64": "aarch64", "amd64": "x86_64"}[runtime.GOARCH]
	if cpu == "" {
		return ""
	}
	switch runtime.GOOS {
	case "android":
		// Keep the Android host distinct from a Linux archive target.
		return "android-" + cpu
	case "linux":
		// Suppress Android userspace masquerading as a desktop Linux build.
		if strings.Contains(os.Getenv("PREFIX"), "com.termux") {
			return ""
		}
		for _, program := range []string{"/bin/sh", "/usr/bin/env", "/bin/ls"} {
			f, e := elf.Open(program)
			if e != nil {
				continue
			}
			loader := ""
			for _, p := range f.Progs {
				if p.Type == elf.PT_INTERP {
					b, _ := io.ReadAll(io.LimitReader(p.Open(), 1024))
					loader = string(b)
					break
				}
			}
			f.Close()
			if strings.Contains(loader, "ld-musl-") {
				return "linux-" + cpu + "-musl"
			}
			if strings.Contains(loader, "ld-linux-") || strings.Contains(loader, "ld-linux.") {
				return "linux-" + cpu
			}
		}
	case "darwin", "windows":
		return runtime.GOOS + "-" + cpu
	}
	return ""
}

var (
	profileID = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9_-]{0,127}$`)
	release   = regexp.MustCompile(`^[0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9}(-preview\.[1-9][0-9]{0,8})?$`)
	buildID   = regexp.MustCompile(`^[A-Z2-7]{26,64}$`)
)

func validHash(s string) bool { _, e := hex.DecodeString(s); return len(s) == 64 && e == nil }

func locate(ctx context.Context, name string) (*Program, error) {
	if strings.ContainsAny(name, "\r\n\x00") || len(name) > 4096 || name == "" {
		return nil, ErrRuntime
	}
	if !filepath.IsAbs(name) {
		if filepath.Base(name) != name {
			return nil, ErrRuntime
		}
		p, e := exec.LookPath(name)
		if e != nil || !filepath.IsAbs(p) {
			return nil, ErrRuntime
		}
		name = p
	}
	p, e := filepath.EvalSymlinks(name)
	if e != nil {
		return nil, ErrRuntime
	}
	fi, e := os.Lstat(p)
	if e != nil || !fi.Mode().IsRegular() || fi.Size() < 1 || fi.Size() > maxPayload ||
		runtime.GOOS != "windows" && (fi.Mode().Perm()&0111 == 0 || fi.Mode()&(os.ModeSetuid|os.ModeSetgid|0022) != 0) {
		return nil, ErrRuntime
	}
	hash, e := digestFile(ctx, p, maxPayload)
	if e != nil {
		return nil, e
	}
	return &Program{p, hash, fi.Size()}, nil
}

func inside(a, b string) bool {
	r, e := filepath.Rel(a, b)
	return e == nil && filepath.IsLocal(r)
}

func (s *Store) directory(id string) (string, error) {
	if !profileID.MatchString(id) || !filepath.IsAbs(s.base) {
		return "", ErrUnsafe
	}
	dir := filepath.Join(s.base, hexSum([]byte(id)))
	if e := os.MkdirAll(dir, 0700); e != nil {
		return "", ErrSpace
	}
	real, e := filepath.EvalSymlinks(dir)
	if e != nil || real != dir {
		return "", ErrUnsafe
	}
	info, e := os.Stat(dir)
	if e != nil || !info.IsDir() || runtime.GOOS != "windows" && info.Mode().Perm()&0077 != 0 {
		return "", ErrUnsafe
	}
	return dir, nil
}

func takeLock(dir, name string, shared bool) (*os.File, error) {
	file := filepath.Join(dir, name+".lock")
	if item, e := os.Lstat(file); e == nil && !item.Mode().IsRegular() {
		return nil, ErrUnsafe
	}
	f, e := os.OpenFile(file, os.O_RDWR|os.O_CREATE, 0600)
	if e != nil {
		return nil, ErrBusy
	}
	if e = lockFile(f, shared); e != nil {
		f.Close()
		return nil, e
	}
	return f, nil
}

func read(dir, profile string) (State, error) {
	var state State
	file := filepath.Join(dir, "installations.json")
	info, e := os.Lstat(file)
	if errors.Is(e, fs.ErrNotExist) {
		return State{Schema: 1}, nil
	}
	if e != nil || !info.Mode().IsRegular() || info.Size() > 2<<20 {
		return state, ErrUnsafe
	}
	b, e := os.ReadFile(file)
	if e != nil || json.Unmarshal(b, &state, json.RejectUnknownMembers(true)) != nil || state.Schema != 1 || len(state.Versions) > 64 {
		return state, ErrUnsafe
	}
	seen := map[string]bool{}
	for _, v := range state.Versions {
		if !buildID.MatchString(v.Build) || v.Profile != profile || v.Destination != filepath.Join(dir, v.Build, "tree") || seen[v.Build] {
			return state, ErrUnsafe
		}
		seen[v.Build] = true
	}
	if state.Active != "" && !seen[state.Active] || state.Previous != "" && !seen[state.Previous] {
		return state, ErrUnsafe
	}
	return state, nil
}

func save(dir string, state State) error {
	b, e := json.Marshal(state)
	if e != nil || len(b) > 2<<20 || len(state.Versions) > 64 {
		return ErrUnsafe
	}
	file, e := os.CreateTemp(dir, ".state-")
	if e != nil {
		return ErrSpace
	}
	name := file.Name()
	defer os.Remove(name)
	_, e = file.Write(b)
	if e == nil {
		e = file.Sync()
	}
	closeErr := file.Close()
	if e != nil || closeErr != nil || os.Rename(name, filepath.Join(dir, "installations.json")) != nil {
		return ErrSpace
	}
	if fs, e := os.Open(dir); e == nil {
		_ = fs.Sync()
		_ = fs.Close()
	}
	return nil
}

func (s *Store) proposal(ctx context.Context, dir string, q Request) (Plan, error) {
	var plan Plan
	if q.Source == nil || s.target == "" {
		return plan, ErrPolicy
	}
	src := *q.Source
	mobile := s.target == termuxTarget && termuxBinary(src)
	if runtime.GOOS == "android" && src.Kind != "npx" && !mobile {
		return plan, ErrPolicy
	}
	if src.Status != "" && src.Status != "active" || len(src.Terms) > 2048 || len(src.Publisher) > 8192 || !release.MatchString(src.Version) || !src.Preview && strings.Contains(src.Version, "-") ||
		len(src.Key) > 256 || len(src.ID) > 128 || len(src.Origin) > 2048 || src.Key == "" || src.ID == "" || src.Origin == "" {
		return plan, ErrUnsafe
	}
	if q.Project != "" {
		project, e := filepath.EvalSymlinks(q.Project)
		if e != nil || !filepath.IsAbs(project) || inside(project, s.base) || inside(s.base, project) {
			return plan, ErrPolicy
		}
	}
	id := rand.Text()
	plan = Plan{Profile: q.Profile, Build: id, Target: s.target, Source: src, Entry: q.Entry,
		Destination: filepath.Join(dir, id, "tree"), Free: s.space(dir), Expires: time.Now().Add(15 * time.Minute).UnixMilli()}
	if plan.Free < reserve {
		return Plan{}, ErrSpace
	}
	if src.Kind == "binary" {
		if mobile && !termuxDirect(src) {
			path, err := termuxLoader(src)
			if err != nil {
				return Plan{}, err
			}
			plan.Runtime, err = locate(ctx, path)
			if err != nil {
				return Plan{}, err
			}
		} else if !mobile && src.Target != s.target {
			return Plan{}, ErrPolicy
		}
		if !validHash(src.Digest) {
			return Plan{}, ErrIntegrity
		}
		plan.Source.Digest = strings.ToLower(src.Digest)
		u, e := url.Parse(src.URL)
		if e != nil || !publicURL(u) || len(src.URL) > 4096 {
			return Plan{}, ErrUnsafe
		}
		for key := range u.Query() {
			if unsafeParam.MatchString(key) {
				return Plan{}, ErrUnsafe
			}
		}
		cmd, e := relative(strings.ReplaceAll(src.Command, "\\", "/"))
		if e != nil || runtime.GOOS == "windows" && !strings.HasSuffix(strings.ToLower(cmd), ".exe") {
			return Plan{}, ErrPolicy
		}
		if q.Local != "" {
			if !filepath.IsAbs(q.Local) || inside(s.base, q.Local) {
				return Plan{}, ErrUnsafe
			}
			file, e := filepath.EvalSymlinks(q.Local)
			if e != nil || file != q.Local || !verifiedFile(ctx, file, plan.Source.Digest) {
				return Plan{}, ErrIntegrity
			}
			plan.Local = file
		}
		plan.Entry = cmd
	} else {
		if e := plan.packages(ctx, q); e != nil {
			return Plan{}, e
		}
	}
	return plan, nil
}

var unsafeParam = regexp.MustCompile(`(?i)(auth|token|password|signature|secret|credential|key)`)

func (s *Store) handle(ctx context.Context, profile string, block func(context.Context, string, *State) error) (State, error) {
	dir, err := s.directory(profile)
	if err != nil {
		return State{}, err
	}
	lock, err := takeLock(dir, "manifest", false)
	if err != nil {
		return State{}, err
	}
	defer lock.Close()
	state, err := read(dir, profile)
	if err != nil {
		return State{}, err
	}
	ctx, cancel := context.WithCancel(ctx)
	s.mu.Lock()
	s.work[profile] = cancel
	s.mu.Unlock()
	defer func() { s.mu.Lock(); delete(s.work, profile); s.mu.Unlock(); cancel() }()
	if err := block(ctx, dir, &state); err != nil {
		return State{}, err
	}
	if err := save(dir, state); err != nil {
		return State{}, err
	}
	return state, nil
}
func (s *Store) Stop() {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, cancel := range s.work {
		cancel()
	}
}

func (s *Store) Do(ctx context.Context, op string, q Request, trust bool) (any, error) {
	if !profileID.MatchString(q.Profile) {
		return nil, ErrUnsafe
	}
	switch op {
	case "install_locate":
		return locate(ctx, q.Program)
	case "install_state":
		dir, e := s.directory(q.Profile)
		if e != nil {
			return nil, e
		}
		return read(dir, q.Profile)
	case "install_cancel":
		if !trust {
			return nil, ErrPolicy
		}
		s.mu.Lock()
		defer s.mu.Unlock()
		if stop := s.work[q.Profile]; stop != nil {
			stop()
		}
		return struct{}{}, nil
	}
	if !trust && op != "install_preview" {
		return nil, ErrPolicy
	}
	return s.handle(ctx, q.Profile, func(ctx context.Context, dir string, state *State) error {
		if op == "install_preview" {
			if q.Source != nil {
				if e := rollout.Check(rollout.Install, q.Profile, q.Source.releaseIdentity()); e != nil {
					return e
				}
			}
			p, err := s.proposal(ctx, dir, q)
			if err != nil {
				return err
			}
			state.Versions = slices.DeleteFunc(state.Versions, func(v Version) bool { return v.State == "review" && v.Expires < time.Now().UnixMilli() })
			state.Versions = append(state.Versions, Version{Plan: p, State: "review"})
			return nil
		}
		i := slices.IndexFunc(state.Versions, func(v Version) bool { return v.Build == q.Build })
		if i < 0 {
			return ErrStale
		}
		v := &state.Versions[i]
		build := filepath.Join(dir, v.Build)
		if op == "install_remove" {
			if state.Active == q.Build {
				return ErrBusy
			}
			lease, e := takeLock(dir, v.Build, false)
			if e != nil {
				return e
			}
			defer lease.Close()
			if state.Previous == q.Build {
				state.Previous = ""
			}
			v.State = "removing"
			if e = save(dir, *state); e != nil {
				return e
			}
			if e = s.remove(build); e != nil {
				return ErrBusy
			}
			state.Versions = slices.Delete(state.Versions, i, i+1)
			return nil
		}
		if op == "install_disable" {
			if state.Active != q.Build {
				return ErrStale
			}
			state.Previous = state.Active
			state.Active = ""
			return nil
		}
		// Never trust a replacement source in a follow-up request.
		if op != "install_verify" {
			if e := rollout.Check(rollout.Install, v.Profile, v.Source.releaseIdentity()); e != nil {
				return e
			}
		}
		if v.Target != s.target || s.target == "" {
			return ErrPolicy
		}
		switch op {
		case "install_activate", "install_rollback":
			if v.State != "tested" || v.Tested == "" || state.Active == q.Build {
				return ErrStale
			}
			if op == "install_rollback" && state.Previous != q.Build {
				return ErrStale
			}
			if err := v.verify(ctx); err != nil {
				return err
			}
			state.Previous, state.Active = state.Active, v.Build
			return nil
		case "install_verify":
			return v.verify(ctx)
		case "install_acquire":
			if !slices.Contains([]string{"review", "acquiring"}, v.State) || v.Expires < time.Now().UnixMilli() {
				return ErrStale
			}
			if e := os.MkdirAll(build, 0700); e != nil {
				return ErrSpace
			}
			if real, e := filepath.EvalSymlinks(build); e != nil || real != build {
				return ErrUnsafe
			}
			v.State = "acquiring"
			if e := save(dir, *state); e != nil {
				return e
			}
			if v.Source.Kind == "binary" {
				file := filepath.Join(build, "payload")
				if f, e := os.Lstat(file); e == nil && !f.Mode().IsRegular() {
					return ErrUnsafe
				}
				get := s.get
				if v.Local != "" {
					get = localDownload(v.Local)
				}
				if e := fetch(ctx, get, file, v.Source.URL, v.Source.Digest, s.space(dir)); e != nil {
					return e
				}
				v.Lock = v.Source.Digest
			} else if err := v.lockDependencies(ctx, s.run, build); err != nil {
				return err
			}
			v.State = "acquired"
		case "install_stage":
			if v.State != "acquired" && v.State != "staging" {
				return ErrStale
			}
			if real, e := filepath.EvalSymlinks(build); e != nil || real != build {
				return ErrUnsafe
			}
			v.State = "staging"
			if e := save(dir, *state); e != nil {
				return e
			}
			if e := s.remove(v.Destination); e != nil {
				return ErrBusy
			}
			if os.Mkdir(v.Destination, 0700) != nil {
				return ErrSpace
			}
			if s.space(dir) < reserve {
				return ErrSpace
			}
			if v.Source.Kind == "binary" {
				file := filepath.Join(build, "payload")
				if !verifiedFile(ctx, file, v.Source.Digest) {
					return ErrIntegrity
				}
				if err := extract(ctx, file, v.Destination, v.Entry, s.space(dir)); err != nil {
					return err
				}
				v.EntryPath = v.Entry
				v.Program = filepath.Join(v.Destination, filepath.FromSlash(v.Entry))
				if v.Target == termuxTarget && !termuxBinary(v.Source) {
					return ErrPolicy
				}
				if v.Target == termuxTarget && !termuxDirect(v.Source) {
					if v.Runtime == nil || !verifiedFile(ctx, v.Runtime.Path, v.Runtime.Digest) {
						return ErrIntegrity
					}
					v.Prefix = loaderArgs(v.Source, v.Runtime.Path, v.Program)
					v.Program = v.Runtime.Path
				}
			} else if err := v.stageDependencies(ctx, s.run, build); err != nil {
				return err
			}
			if _, err := locate(ctx, v.Program); err != nil {
				return err
			}
			stamp, e := tree(ctx, v.Destination)
			if e != nil {
				return e
			}
			v.Stamp = stamp
			v.State = "staged"
		default:
			return ErrPolicy
		}
		return nil
	})
}

func (v Version) verify(ctx context.Context) error {
	if v.State != "staged" && v.State != "tested" {
		return ErrStale
	}
	stamp, e := tree(ctx, v.Destination)
	if e != nil || stamp != v.Stamp {
		return ErrIntegrity
	}
	if v.Runtime != nil && !verifiedFile(ctx, v.Runtime.Path, v.Runtime.Digest) {
		return ErrIntegrity
	}
	entry, e := relative(v.EntryPath)
	if e != nil {
		return ErrIntegrity
	}
	path := filepath.Join(v.Destination, filepath.FromSlash(entry))
	if v.Target == termuxTarget && v.Source.Kind == "binary" {
		if !termuxBinary(v.Source) || v.Source.Command != "./"+entry {
			return ErrIntegrity
		}
		if termuxDirect(v.Source) {
			if v.Runtime != nil || v.Program != path || len(v.Prefix) != 0 {
				return ErrIntegrity
			}
			return nil
		}
		loader, err := termuxLoader(v.Source)
		if err != nil || v.Runtime == nil || v.Runtime.Path != loader ||
			v.Program != loader || !slices.Equal(v.Prefix, loaderArgs(v.Source, loader, path)) {
			return ErrIntegrity
		}
		return nil
	}
	if v.Runtime == nil {
		if v.Program != path || len(v.Prefix) != 0 {
			return ErrIntegrity
		}
	} else {
		want := []string{path}
		if v.Source.Kind == "uvx" {
			want = []string{"-I", "-B", "-S", path}
		}
		if v.Program != v.Runtime.Path || !slices.Equal(v.Prefix, want) {
			return ErrIntegrity
		}
	}
	return nil
}

// A checked version is usable for a connection test. A real chat also needs
// the active pointer. A shared file lease survives activation of a successor.
func (s *Store) Lease(ctx context.Context, profile, build string, active bool) (Version, *os.File, error) {
	dir, e := s.directory(profile)
	if e != nil || !buildID.MatchString(build) {
		return Version{}, nil, ErrUnsafe
	}
	guard, e := takeLock(dir, "manifest", true)
	if e != nil {
		return Version{}, nil, e
	}
	defer guard.Close()
	state, e := read(dir, profile)
	if e != nil || active && state.Active != build {
		return Version{}, nil, ErrStale
	}
	for _, v := range state.Versions {
		if v.Build != build {
			continue
		}
		if s.target == "" || v.Target != s.target {
			return Version{}, nil, ErrPolicy
		}
		if e := rollout.Check(rollout.Launch, v.Profile, v.Source.releaseIdentity()); e != nil {
			return Version{}, nil, e
		}
		f, e := takeLock(dir, build, true)
		if e != nil {
			return Version{}, nil, e
		}
		if e = v.verify(ctx); e != nil {
			f.Close()
			return Version{}, nil, e
		}
		return v, f, nil
	}
	return Version{}, nil, ErrStale
}

func (s *Store) MarkTested(ctx context.Context, profile, build, stamp string) error {
	if !validHash(stamp) {
		return ErrUnsafe
	}
	_, e := s.handle(ctx, profile, func(ctx context.Context, _ string, state *State) error {
		for i := range state.Versions {
			v := &state.Versions[i]
			if v.Build == build {
				if e := v.verify(ctx); e != nil {
					return e
				}
				v.State = "tested"
				v.Tested = stamp
				return nil
			}
		}
		return ErrStale
	})
	return e
}
