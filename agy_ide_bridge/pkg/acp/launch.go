package acp

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"time"

	"gemini-server/pkg/acp/internal/rollout"
	"gemini-server/pkg/procgroup"
)

// Launch is resolved on the host. It is not the shape of an HTTP request.
// Args are literal argv entries. Env is the complete, explicitly reviewed set.
type Launch struct {
	source             rollout.Release
	privateHome        string // host-derived, only materialized after launch approval
	Program, Workspace string
	Args               []string
	Env                map[string]string
	Profile, Account   string
	Revision           uint64
	Preference         Preference
	Features           ClientFeatures
	Settings           *ProfileReport
}

type Review struct {
	Dialect     int      `json:"dialect"`
	Host        string   `json:"host"`
	Chat        string   `json:"chat"`
	WorkspaceID string   `json:"workspaceId"`
	ID          string   `json:"id"`
	Profile     string   `json:"profile"`
	Revision    uint64   `json:"revision"`
	Program     string   `json:"program"`
	Workspace   string   `json:"workspace"`
	SHA256      string   `json:"sha256"`
	Args        []string `json:"args"`
	EnvNames    []string `json:"envNames"`
	Platform    string   `json:"platform"`
	Expires     int64    `json:"expires"`
}

type plan struct {
	review       Review
	spec         Launch
	binary, root os.FileInfo
	additional   map[string]os.FileInfo
}

func inspect(path string, folder bool) (os.FileInfo, error) {
	if !filepath.IsAbs(path) || path != filepath.Clean(path) {
		return nil, ErrDenied
	}
	actual, err := filepath.EvalSymlinks(path)
	if err != nil || actual != path {
		return nil, ErrDenied
	}
	fi, err := os.Lstat(path)
	if err != nil || fi.IsDir() != folder || fi.Mode()&os.ModeSymlink != 0 {
		return nil, ErrDenied
	}
	if !folder {
		if !fi.Mode().IsRegular() || fi.Size() < 1 || fi.Size() > 512<<20 {
			return nil, ErrDenied
		}
		if runtime.GOOS == "windows" {
			if !strings.EqualFold(filepath.Ext(path), ".exe") {
				return nil, ErrDenied
			}
		} else if fi.Mode()&(os.ModeSetuid|os.ModeSetgid|0022) != 0 || fi.Mode()&0111 == 0 {
			return nil, ErrDenied
		}
	}
	return fi, nil
}

func fingerprint(path string, info os.FileInfo) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", ErrDenied
	}
	defer f.Close()
	return openedFingerprint(f, info)
}

func openedFingerprint(f *os.File, info os.FileInfo) (string, error) {
	before, err := f.Stat()
	if err != nil || !os.SameFile(info, before) {
		return "", ErrStale
	}
	hash := sha256.New()
	n, err := io.Copy(hash, io.LimitReader(f, info.Size()+1))
	after, e := f.Stat()
	if err != nil || e != nil || n != info.Size() || !after.ModTime().Equal(info.ModTime()) {
		return "", ErrStale
	}
	return hex.EncodeToString(hash.Sum(nil)), nil
}

func safeName(s string) bool {
	if len(s) < 1 || len(s) > 128 {
		return false
	}
	for i, r := range s {
		if !(r == '_' || r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || i > 0 && r >= '0' && r <= '9') {
			return false
		}
	}
	return true
}

// Operator rollback applies only to new launches. Never fall through to
// another protocol or mutate a profile when preview is withdrawn.
func previewDisabled() bool { return os.Getenv("ANTIGEM_ACP_DISABLE_PREVIEW") == "1" }

func prepare(spec Launch) (plan, error) {
	if spec.Preference != Stable && previewDisabled() {
		return plan{}, ErrVersion
	}
	var p plan
	if spec.Profile == "" || spec.Account == "" || len(spec.Profile) > 256 || len(spec.Account) > 256 || spec.Revision == 0 || len(spec.Env) > 256 || len(spec.Args) > 256 || spec.Preference < Stable || spec.Preference > PreferPreview {
		return p, ErrDenied
	}
	bin, err := inspect(spec.Program, false)
	if err != nil {
		return p, err
	}
	dir, err := inspect(spec.Workspace, true)
	if err != nil {
		return p, err
	}
	roots := map[string]os.FileInfo{}
	if spec.Settings != nil {
		if len(spec.Settings.Roots) > 32 {
			return p, ErrCapacity
		}
		for _, dir := range spec.Settings.Roots {
			if dir == spec.Workspace || roots[dir] != nil {
				return p, ErrDenied
			}
			info, err := inspect(dir, true)
			if err != nil {
				return p, err
			}
			roots[dir] = info
		}
	}
	stamp, err := fingerprint(spec.Program, bin)
	if err != nil {
		return p, err
	}
	env := make(map[string]string, len(spec.Env))
	seen := make(map[string]bool)
	names := make([]string, 0, len(spec.Env))
	size := len(spec.Program) + len(spec.Workspace)
	for key, value := range spec.Env {
		normalized := key
		if runtime.GOOS == "windows" {
			normalized = strings.ToUpper(key)
		}
		if !safeName(key) || seen[normalized] || strings.ContainsRune(value, 0) {
			return p, ErrDenied
		}
		seen[normalized] = true
		names = append(names, key)
		env[key] = value
		size += len(key) + len(value) + 2
	}
	slices.Sort(names)
	for _, arg := range spec.Args {
		if strings.ContainsRune(arg, 0) {
			return p, ErrDenied
		}
		size += len(arg) + 1
	}
	if size > 96<<10 {
		return p, ErrCapacity
	}
	spec.Env = env
	spec.Args = slices.Clone(spec.Args)
	p = plan{
		review: Review{Profile: spec.Profile, Revision: spec.Revision, Program: spec.Program, Workspace: spec.Workspace, SHA256: stamp, Args: slices.Clone(spec.Args), EnvNames: names, Platform: runtime.GOOS + "/" + runtime.GOARCH},
		spec:   spec, binary: bin, root: dir, additional: roots,
	}
	return p, nil
}

// Recheck the reviewed handles at dispatch. Linux can exec the opened file
// and chdir through the inherited directory descriptor before remapping FDs.
// This prevents a name swap. It cannot contain an untrusted process or
// prevent in-place writes by the same OS principal.
func (p plan) start(ctx context.Context, cmd *exec.Cmd) error {
	return p.startChecked(ctx, cmd, nil)
}

func (p plan) startChecked(ctx context.Context, cmd *exec.Cmd, authorized func() bool) error {
	if p.spec.Preference != Stable && previewDisabled() {
		return ErrVersion
	}
	if !p.rootsCurrent() {
		return ErrStale
	}
	bin, err := inspect(p.spec.Program, false)
	if err != nil || !os.SameFile(bin, p.binary) {
		return ErrStale
	}
	file, e := os.Open(p.spec.Program)
	if e != nil {
		return ErrStale
	}
	defer file.Close()
	workspace, e := os.Open(p.spec.Workspace)
	if e != nil {
		return ErrStale
	}
	defer workspace.Close()
	r, e := workspace.Stat()
	if e != nil || !os.SameFile(p.root, r) {
		return ErrStale
	}
	h, e := openedFingerprint(file, p.binary)
	if e != nil || h != p.review.SHA256 {
		return ErrStale
	}
	if runtime.GOOS == "linux" {
		cmd.ExtraFiles = []*os.File{file}
		cmd.Path = "/proc/self/fd/3"
		cmd.Dir = "/proc/self/fd/" + strconv.Itoa(int(workspace.Fd()))
	} else if e = p.recheck(); e != nil {
		return e
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	if authorized != nil && !authorized() {
		return ErrStale
	}
	if cmd.Start() != nil {
		return ErrLaunch
	}
	return nil
}

func (p plan) rootsCurrent() bool {
	for dir, original := range p.additional {
		fi, e := inspect(dir, true)
		if e != nil || !os.SameFile(original, fi) {
			return false
		}
	}
	return true
}

func (p plan) recheck() error {
	if !p.rootsCurrent() {
		return ErrStale
	}
	b, e := inspect(p.spec.Program, false)
	if e != nil || !os.SameFile(p.binary, b) {
		return ErrStale
	}
	r, e := inspect(p.spec.Workspace, true)
	if e != nil || !os.SameFile(p.root, r) {
		return ErrStale
	}
	return nil
}

type process struct {
	conn   *Conn
	pid    int
	exited chan struct{}
}

func startProcess(ctx context.Context, p plan, limits Limits) (*process, error) {
	// PRoot needs the source of the home bind to exist before the guest starts.
	// A preview cannot create directories. The path is never taken from argv.
	if home := p.spec.privateHome; home != "" {
		for _, dir := range []string{filepath.Dir(home), home} {
			if err := os.Mkdir(dir, 0700); err != nil && !os.IsExist(err) {
				return nil, ErrStorage
			}
			info, err := os.Lstat(dir)
			if err != nil || !info.IsDir() || info.Mode().Perm()&0077 != 0 {
				return nil, ErrStorage
			}
		}
	}
	cmd := exec.Command(p.spec.Program, p.spec.Args...)
	cmd.Dir = p.spec.Workspace
	cmd.Env = make([]string, 0, len(p.spec.Env))
	for _, key := range p.review.EnvNames {
		cmd.Env = append(cmd.Env, key+"="+p.spec.Env[key])
	}
	procgroup.Setup(cmd)
	// Own both ends explicitly. Wait must not close an unread final frame or
	// hang on descendants that still have a copy of the output descriptor.
	var child, parent []*os.File
	for i := 0; i < 3; i++ {
		read, write, err := os.Pipe()
		if err != nil {
			for _, f := range append(child, parent...) {
				f.Close()
			}
			return nil, ErrCapacity
		}
		if i == 0 {
			read, write = write, read
		}
		child = append(child, write)
		parent = append(parent, read)
	}
	cmd.Stdin, cmd.Stdout, cmd.Stderr = child[0], child[1], child[2]
	err := p.start(ctx, cmd)
	for _, f := range child {
		f.Close()
	}
	if err != nil {
		for _, f := range parent {
			f.Close()
		}
		return nil, err
	}
	c, err := New(Streams{Input: parent[0], Output: parent[1], Diagnostics: parent[2]}, limits)
	if err != nil {
		for _, f := range parent {
			f.Close()
		}
		procgroup.Terminate(cmd.Process.Pid, true)
		cmd.Wait()
		return nil, err
	}
	pr := &process{conn: c, pid: cmd.Process.Pid, exited: make(chan struct{})}
	go func() {
		cmd.Wait()
		if runtime.GOOS != "windows" {
			procgroup.Terminate(pr.pid, true)
		}
		close(pr.exited)
	}()
	return pr, nil
}

var ErrLaunch = errors.New("ACP executable could not start")

// Called by a single owner. A viewer detaching never stops the process.
func (p *process) shutdown(grace time.Duration) error {
	p.conn.Close()
	for _, force := range []bool{false, true} {
		select {
		case <-p.exited:
			return nil
		case <-time.After(grace):
		}
		procgroup.Terminate(p.pid, force)
	}
	select {
	case <-p.exited:
		return nil
	case <-time.After(2 * time.Second):
		return ErrUnsettled
	}
}
