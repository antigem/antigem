package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/v2"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

var (
	ErrTerminal        = errors.New("terminal approval required")
	ErrTerminalHost    = errors.New("terminal supervision unavailable")
	ErrTerminalProgram = errors.New("terminal executable unavailable")
	ErrTerminalGone    = errors.New("terminal no longer available")
	ErrItemGone        = errors.New("item cancellation unavailable")
)

const (
	maxTerminalBytes   = 1 << 20
	maxTerminals       = 6
	maxTerminalRuntime = 30 * time.Minute
)

type terminalVariable struct {
	Name  string `json:"name"`
	Value string `json:"value"`
}
type terminalCreate struct {
	Session string             `json:"sessionId"`
	Command string             `json:"command"`
	Args    []string           `json:"args"`
	Cwd     string             `json:"cwd"`
	Env     []terminalVariable `json:"env"`
	Limit   *uint64            `json:"outputByteLimit"`
}

type TerminalReview struct {
	ID          string            `json:"review"`
	Command     string            `json:"command"`
	Program     string            `json:"program"`
	Args        []string          `json:"args"`
	Directory   string            `json:"cwd"`
	Environment map[string]string `json:"environment"`
	Digest      string            `json:"digest"`
	Limit       int               `json:"limit"`
	Seconds     int               `json:"seconds"`
}

type terminalPlan struct {
	plan plan
	view TerminalReview
}

func validateTerminal(q terminalCreate) error {
	if !validID(q.Session) || !authText(q.Command, 4096) || strings.TrimSpace(q.Command) == "" || strings.ContainsAny(q.Command, "\n\r\t") ||
		len(q.Args) > 256 || len(q.Env) > 128 || secretPattern.MatchString(q.Command) {
		return ErrTerminal
	}
	for _, v := range q.Args {
		if !authText(v, 65536) || secretPattern.MatchString(v) || strings.HasPrefix(v, "-") && sensitiveName.MatchString(strings.SplitN(v, "=", 2)[0]) {
			return ErrTerminal
		}
	}
	seen := map[string]bool{}
	for _, kv := range q.Env {
		k := strings.ToUpper(kv.Name)
		if !safeName(kv.Name) || seen[k] || sensitiveName.MatchString(k) || secretPattern.MatchString(kv.Value) || !authText(kv.Value, 16384) {
			return ErrTerminal
		}
		seen[k] = true
		if strings.HasPrefix(k, "LD_") || strings.HasPrefix(k, "DYLD_") || strings.HasPrefix(k, "BASH_FUNC_") {
			return ErrTerminal
		}
		switch k {
		case "BASH_ENV", "ENV", "IFS", "SHELLOPTS", "ZDOTDIR", "GIT_SSH_COMMAND", "GIT_ASKPASS", "NODE_OPTIONS", "PYTHONSTARTUP", "PYTHONPATH", "RUBYOPT", "PERL5OPT", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "COMSPEC", "PATHEXT", "SYSTEMROOT", "WINDIR":
			return ErrTerminal
		}
	}
	if q.Cwd != "" && protectedFile(q.Cwd, false) {
		return ErrFileScope
	}
	return nil
}

func terminalBinary(name, cwd, path string) (string, error) {
	switch {
	case filepath.IsAbs(name):
	case filepath.Base(name) != name:
		if !filepath.IsLocal(name) {
			return "", ErrTerminalProgram
		}
		name = filepath.Join(cwd, name)
	default:
		for _, dir := range filepath.SplitList(path) {
			if !filepath.IsAbs(dir) {
				continue
			}
			entry := filepath.Join(dir, name)
			if runtime.GOOS == "windows" && filepath.Ext(entry) == "" {
				entry += ".exe"
			}
			fi, e := os.Stat(entry)
			if e == nil && fi.Mode().IsRegular() && (runtime.GOOS == "windows" || fi.Mode().Perm()&0111 != 0) {
				name = entry
				break
			}
		}
	}
	if !filepath.IsAbs(name) || name != filepath.Clean(name) {
		return "", ErrTerminalProgram
	}
	real, e := filepath.EvalSymlinks(name)
	if e != nil || protectedFile(real, false) {
		return "", ErrTerminalProgram
	}
	switch strings.TrimSuffix(strings.ToLower(filepath.Base(real)), ".exe") {
	case "su", "sudo", "doas", "pkexec", "runas", "gsudo", "mount", "umount":
		return "", ErrTerminal
	}
	return real, nil
}

func planTerminal(r *run, q terminalCreate, roots []string) (*terminalPlan, error) {
	if e := validateTerminal(q); e != nil {
		return nil, e
	}
	if len(roots) == 0 {
		return nil, ErrFileScope
	}
	cwd := q.Cwd
	if cwd == "" {
		cwd = roots[0]
	}
	root, e := r.fileRoot(cwd, roots)
	if e != nil || protectedFile(cwd, false) {
		return nil, ErrFileScope
	}
	// A child cwd may narrow the working tree. Verify every component.
	rel, e := filepath.Rel(root.path, filepath.Join(cwd, ".acp-cwd-check"))
	if e != nil {
		return nil, ErrFileScope
	}
	parent, dir, e := directoryFor(root, rel)
	if e != nil {
		return nil, ErrFileScope
	}
	parent.Close()
	// Agent launch variables and vault entries are never copied here.
	env := map[string]string{}
	for _, name := range []string{"PATH", "HOME", "LANG", "TMPDIR", "SYSTEMROOT", "USERPROFILE", "TEMP", "TMP", "PREFIX"} {
		if v := os.Getenv(name); v != "" && authText(v, 16384) && !secretPattern.MatchString(v) {
			env[name] = v
		}
	}
	for _, kv := range q.Env {
		name := kv.Name
		if runtime.GOOS == "windows" {
			name = strings.ToUpper(name)
		}
		env[name] = kv.Value
	}
	program, e := terminalBinary(q.Command, cwd, env["PATH"])
	if e != nil {
		return nil, e
	}
	spec := Launch{Program: program, Workspace: cwd, Args: q.Args, Env: env, Profile: r.grant.Profile, Account: r.grant.Account, Revision: r.grant.Revision, Preference: Stable}
	p, e := prepare(spec)
	if e != nil {
		return nil, ErrTerminalProgram
	}
	if !os.SameFile(p.root, dir) {
		return nil, ErrStale
	}
	limit := maxTerminalBytes
	if q.Limit != nil {
		limit = int(min(uint64(maxTerminalBytes), *q.Limit))
	}
	seconds := int(maxTerminalRuntime / time.Second)
	if settings := r.profile.spec.Settings; settings != nil && settings.Timeouts["total"] > 0 {
		seconds = min(seconds, settings.Timeouts["total"])
	}
	return &terminalPlan{plan: p, view: TerminalReview{ID: rand.Text(), Command: q.Command, Program: program, Args: q.Args, Directory: cwd, Environment: env, Digest: p.review.SHA256, Limit: limit, Seconds: seconds}}, nil
}

// A lossless retained tail for valid UTF-8. Carry up to three uncompleted
// bytes across reads and trim whole code points rather than slicing strings.
type terminalTail struct {
	mu          sync.Mutex
	buf         []byte
	start, size int
	pending     []byte
	truncated   bool
}

func (t *terminalTail) appendBytes(b []byte) {
	if len(t.buf) == 0 {
		t.truncated = t.truncated || len(b) > 0
		return
	}
	if len(b) >= len(t.buf) {
		t.truncated = t.truncated || len(b) > len(t.buf) || t.size > 0
		t.start = 0
		t.size = copy(t.buf, b[len(b)-len(t.buf):])
		return
	}
	room := len(t.buf) - t.size
	if len(b) > room {
		lost := len(b) - room
		t.truncated = true
		t.start = (t.start + lost) % len(t.buf)
		t.size -= lost
	}
	at := (t.start + t.size) % len(t.buf)
	n := copy(t.buf[at:], b)
	copy(t.buf, b[n:])
	t.size += len(b)
}
func (t *terminalTail) Write(data []byte) (int, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	n := len(data)
	if len(t.pending) > 0 {
		data = append(t.pending, data...)
		t.pending = nil
	}
	begin := 0
	for i := 0; i < len(data); {
		if data[i] < utf8.RuneSelf {
			i++
			continue
		}
		if !utf8.FullRune(data[i:]) {
			t.pending = slices.Clone(data[i:])
			data = data[:i]
			break
		}
		_, size := utf8.DecodeRune(data[i:])
		if size == 1 {
			t.appendBytes(data[begin:i])
			t.appendBytes([]byte("\ufffd"))
			begin = i + 1
		}
		i += size
	}
	t.appendBytes(data[begin:])
	return n, nil
}
func (t *terminalTail) finish() {
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(t.pending) > 0 {
		t.appendBytes([]byte("\ufffd"))
		t.pending = nil
	}
}
func (t *terminalTail) tail(limit int) (string, bool) {
	t.mu.Lock()
	defer t.mu.Unlock()
	n := min(t.size, limit)
	if n == 0 {
		return "", t.truncated || t.size > 0
	}
	at := (t.start + t.size - n) % len(t.buf)
	result := make([]byte, n)
	first := copy(result, t.buf[at:])
	copy(result[first:], t.buf[:n-first])
	for len(result) > 0 && !utf8.RuneStart(result[0]) {
		result = result[1:]
	}
	return string(result), t.truncated || t.size > n
}

type terminalExit struct {
	ExitCode *int    `json:"exitCode"`
	Signal   *string `json:"signal"`
}
type terminalOutput struct {
	Output    string        `json:"output"`
	Truncated bool          `json:"truncated"`
	Exit      *terminalExit `json:"exitStatus,omitzero"`
}

type TerminalRow struct {
	ID          string        `json:"terminalId"`
	Session     string        `json:"sessionId,omitempty"`
	PID         int           `json:"pid"`
	State       string        `json:"state"`
	Created     int64         `json:"created"`
	Command     string        `json:"command,omitempty"`
	Cwd         string        `json:"cwd,omitempty"`
	Exit        *terminalExit `json:"exitStatus,omitzero"`
	Live        bool          `json:"live,omitempty"`
	Released    bool          `json:"released,omitempty"`
	Interrupted bool          `json:"interrupted,omitempty"`
}

// One private journal row per approved start, no command, path or output.
// A PID here is historical evidence only. Never signal a recovered number.
func (j *Journal) noteTerminal(owner string, row TerminalRow) error {
	if _, e := j.db.Exec(`CREATE TABLE IF NOT EXISTS acp_terminal (
		owner TEXT NOT NULL, id TEXT NOT NULL, pid INTEGER NOT NULL, started INTEGER NOT NULL, state TEXT NOT NULL,
		PRIMARY KEY(owner,id)) WITHOUT ROWID`); e != nil {
		return ErrStorage
	}
	if _, e := j.db.Exec(`INSERT INTO acp_terminal (owner,id,pid,started,state) VALUES(?,?,?,?,?)
		ON CONFLICT(owner,id) DO UPDATE SET state=excluded.state,pid=excluded.pid`, owner, row.ID, row.PID, row.Created, row.State); e != nil {
		return ErrStorage
	}
	if row.State != "running" && row.State != "launching" && row.State != "uncertain" {
		_, _ = j.db.Exec(`DELETE FROM acp_terminal WHERE owner=? AND id IN
			(SELECT id FROM acp_terminal WHERE owner=? AND state NOT IN ('running','launching','uncertain')
			ORDER BY started DESC LIMIT -1 OFFSET 64)`, owner, owner)
	}
	return nil
}
func (j *Journal) terminalHistory(owner string) ([]TerminalRow, error) {
	var count int
	if j.db.QueryRow(`SELECT COUNT(*) FROM sqlite_master WHERE name='acp_terminal' AND type='table'`).Scan(&count) != nil {
		return nil, ErrStorage
	}
	if count == 0 {
		return nil, nil
	}
	rows, e := j.db.Query(`SELECT id,pid,started,state FROM acp_terminal WHERE owner=? ORDER BY state IN ('running','launching','uncertain') DESC,started DESC LIMIT 128`, owner)
	if e != nil {
		return nil, ErrStorage
	}
	defer rows.Close()
	var out []TerminalRow
	for rows.Next() {
		var item TerminalRow
		if rows.Scan(&item.ID, &item.PID, &item.Created, &item.State) != nil {
			return nil, ErrStorage
		}
		item.Released = true
		if item.State == "running" || item.State == "launching" || item.State == "uncertain" {
			item.Interrupted = true
			item.State = "uncertain"
		}
		out = append(out, item)
	}
	if rows.Err() != nil {
		return nil, ErrStorage
	}
	return out, nil
}

type terminalJob struct {
	mu      sync.Mutex
	info    TerminalRow
	done    chan struct{}
	tree    terminalTree
	output  terminalTail
	cmd     *exec.Cmd
	reader  *os.File
	owner   string
	journal *Journal
	seconds int
}

func (j *terminalJob) row() TerminalRow { j.mu.Lock(); defer j.mu.Unlock(); return j.info }
func (j *terminalJob) snapshot(limit int) terminalOutput {
	r := j.row()
	text, truncated := j.output.tail(limit)
	return terminalOutput{text, truncated, r.Exit}
}
func (j *terminalJob) terminate(reason string) error {
	j.mu.Lock()
	defer j.mu.Unlock()
	if !j.info.Live {
		return nil
	}
	if j.tree.kill() != nil {
		j.info.Interrupted = true
		return ErrUnsettled
	}
	if j.info.State == "running" {
		j.info.State = reason
	}
	return nil
}

func launchTerminal(ctx context.Context, p *terminalPlan, journal *Journal, owner, session string, authorized func() bool) (*terminalJob, error) {
	r := p.view
	cmd := exec.Command(r.Program, r.Args...)
	cmd.Dir = r.Directory
	cmd.Env = make([]string, 0, len(r.Environment))
	for _, k := range p.plan.review.EnvNames {
		cmd.Env = append(cmd.Env, k+"="+r.Environment[k])
	}
	reader, writer, e := os.Pipe()
	if e != nil {
		return nil, ErrCapacity
	}
	cmd.Stdout = writer
	cmd.Stderr = writer
	defer writer.Close()
	tree, e := configureTree(cmd)
	if e != nil {
		reader.Close()
		return nil, e
	}
	job := &terminalJob{info: TerminalRow{ID: rand.Text(), Session: session, Created: time.Now().UnixMilli(), Command: r.Program, Cwd: r.Directory, State: "launching"},
		done: make(chan struct{}), reader: reader, tree: tree, cmd: cmd, journal: journal, owner: owner, seconds: r.Seconds}
	abort := func(err error) (*terminalJob, error) {
		reader.Close()
		job.tree.close()
		if cmd.Process != nil {
			_ = cmd.Process.Kill()
			_ = cmd.Wait()
		}
		job.info.State = "failed"
		_ = journal.noteTerminal(owner, job.info)
		return nil, err
	}
	if journal.noteTerminal(owner, job.info) != nil {
		return abort(ErrStorage)
	}
	if e = p.plan.startChecked(ctx, cmd, authorized); e != nil {
		return abort(e)
	}
	job.info.PID = cmd.Process.Pid
	if e = job.tree.attach(cmd); e != nil {
		return abort(e)
	}
	job.info.Live = true
	job.info.State = "running"
	if journal.noteTerminal(owner, job.info) != nil {
		// A process may already have made changes. Terminate and reconcile.
		job.info.Interrupted = true
		_ = job.terminate("uncertain")
		return job, ErrUnsettled
	}
	job.output.buf = make([]byte, r.Limit)
	return job, nil
}

func (j *terminalJob) supervise(ctx context.Context, c *Conn) {
	// One stream for stdout and stderr preserves the order in which the OS
	// observed writes. Wait never owns this pipe or the bytes after exit.
	drained := make(chan struct{})
	go func() {
		defer close(drained)
		defer j.reader.Close()
		var buf [32768]byte
		for {
			n, e := j.reader.Read(buf[:])
			if n > 0 {
				_, _ = j.output.Write(buf[:n])
			}
			if e != nil || n == 0 {
				return
			}
		}
	}()
	exited := make(chan struct{})
	go func() { _ = j.cmd.Wait(); close(exited) }()
	timer := time.NewTimer(time.Duration(j.seconds) * time.Second)
	defer timer.Stop()
	select {
	case <-exited:
	case <-ctx.Done():
		_ = j.terminate("stopped")
	case <-c.done:
		_ = j.terminate("stopped")
	case <-timer.C:
		_ = j.terminate("timeout")
	}
	select {
	case <-exited:
	case <-time.After(3 * time.Second):
		j.mu.Lock()
		j.info.Interrupted = true
		j.mu.Unlock()
	}
	j.mu.Lock()
	if j.tree.close() != nil {
		j.info.Interrupted = true
	}
	j.mu.Unlock()
	select {
	case <-drained:
	case <-time.After(time.Second):
		j.reader.Close()
		<-drained
		j.mu.Lock()
		j.info.Interrupted = true
		j.mu.Unlock()
	}
	j.output.finish()
	j.mu.Lock()
	select {
	case <-exited:
		status := exitDetails(j.cmd.ProcessState)
		j.info.Exit = &status
	default:
		j.info.Interrupted = true
	}
	if j.info.Interrupted {
		j.info.State = "uncertain"
	} else if j.info.State == "running" {
		j.info.State = "exited"
	}
	j.info.Live = false
	info := j.info
	j.mu.Unlock()
	if j.journal.noteTerminal(j.owner, info) != nil {
		j.mu.Lock()
		j.info.Interrupted = true
		j.info.State = "uncertain"
		j.mu.Unlock()
	}
	close(j.done)
	c.mu.Lock()
	if c.err == nil {
		c.emit(Event{Kind: "terminal_exit", Method: "terminal/output", Params: encode(map[string]string{"terminalId": info.ID})})
	}
	c.mu.Unlock()
}

// The connection lock protects membership. The writer, process and control
// requests have separate lifetimes. A cancelled wait never stops the job.
type terminalBook struct {
	starting int
	jobs     map[string]*terminalJob
	recent   []*terminalJob
}

func (t *terminalBook) running() bool {
	if t.starting > 0 {
		return true
	}
	for _, j := range t.jobs {
		if j.row().Live {
			return true
		}
	}
	return false
}
func (t *terminalBook) stop() {
	for _, j := range t.jobs {
		_ = j.terminate("stopped")
	}
}
func (t *terminalBook) release(id string) {
	job := t.jobs[id]
	if job == nil {
		return
	}
	delete(t.jobs, id)
	job.mu.Lock()
	job.info.Released = true
	job.mu.Unlock()
	t.recent = append([]*terminalJob{job}, t.recent[:min(7, len(t.recent))]...)
}
func (c *Conn) hasTerminals() bool { c.mu.Lock(); defer c.mu.Unlock(); return c.terminals.running() }

func (c *Conn) terminalOffer(f frame, d *Decision) error {
	if c.peer.Version != 1 {
		return ErrDenied
	}
	return c.prepareTerminalOffer(f, d)
}
func (c *Conn) prepareTerminalOffer(f frame, d *Decision) error {
	var q terminalCreate
	if json.Unmarshal(f.Params, &q) != nil || !c.knownSession(q.Session) || validateTerminal(q) != nil {
		return ErrTerminal
	}
	d.Kind = "terminal"
	d.Session = q.Session
	d.Title = q.Command
	d.command = &q
	return nil
}
func (c *Conn) terminalMethod(key string, f frame) error {
	var q struct {
		Session string `json:"sessionId"`
		ID      string `json:"terminalId"`
	}
	if c.peer.Version != 1 || json.Unmarshal(f.Params, &q) != nil || !c.knownSession(q.Session) {
		return c.reject(f.ID, -32602)
	}
	job := c.terminals.jobs[q.ID]
	if job == nil || job.row().Session != q.Session {
		return c.reject(f.ID, -32602)
	}
	switch f.Method {
	case "terminal/output":
		// Quoted control characters may expand sixfold. Keep wire packets bounded.
		payload := encode(job.snapshot(maxTerminalBytes))
		if len(payload)+len(f.ID)+64 > c.limits.Frame {
			payload = encode(job.snapshot(max(0, (c.limits.Frame-256-len(f.ID))/6)))
		}
		return c.enqueue(frame{ID: f.ID, Result: payload}, "")
	case "terminal/kill":
		if e := job.terminate("stopped"); e != nil {
			return c.reject(f.ID, -32603)
		}
		return c.enqueue(frame{ID: f.ID, Result: encode(struct{}{})}, "")
	case "terminal/release":
		if e := job.terminate("stopped"); e != nil {
			return c.reject(f.ID, -32603)
		}
		c.terminals.release(q.ID)
	case "terminal/wait_for_exit":
		if len(c.incoming) >= max(1, c.limits.InFlight-2) {
			return c.reject(f.ID, -32603)
		}
	default:
		return c.reject(f.ID, -32601)
	}
	cb := &callback{id: f.ID, event: Event{Kind: "terminal_wait", Method: f.Method}, internal: true, cancel: make(chan struct{})}
	c.incoming[key] = cb
	cb.timer = time.AfterFunc(maxTerminalRuntime+5*time.Second, func() {
		c.mu.Lock()
		if c.incoming[key] == cb {
			_ = c.cancelCallback(key)
		}
		c.mu.Unlock()
	})
	c.workers.Go(func() {
		select {
		case <-c.done:
			return
		case <-cb.cancel:
			return
		case <-job.done:
		}
		c.mu.Lock()
		var err error
		if c.incoming[key] == cb {
			row := job.row()
			reply := frame{ID: f.ID, Result: encode(struct{}{})}
			if f.Method == "terminal/wait_for_exit" {
				reply.Result = encode(row.Exit)
			}
			if row.Interrupted || row.Exit == nil {
				reply = rpcError(f.ID, -32603)
			}
			err = c.answer(key, cb, reply, "terminal_ready")
		}
		c.mu.Unlock()
		if err != nil {
			c.stop(err)
		}
	})
	return nil
}
