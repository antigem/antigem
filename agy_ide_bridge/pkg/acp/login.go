package acp

import (
	"bytes"
	"context"
	"crypto/rand"
	"io"
	"maps"
	"runtime"
	"slices"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/acp/internal/rollout"
	"gemini-server/pkg/term"
)

type LoginScreen struct {
	Output    string `json:"output"`
	Exit      *int   `json:"exit,omitzero"`
	Truncated bool   `json:"truncated"`
	Cancelled bool   `json:"cancelled"`
}

type loginProcess struct {
	mu     sync.Mutex
	proc   term.PrivateProcess
	screen LoginScreen
	end    chan struct{}
}
type LoginReview struct {
	ID        string   `json:"id"`
	Program   string   `json:"program"`
	Digest    string   `json:"digest"`
	Directory string   `json:"directory"`
	Args      []string `json:"args"`
	Added     []string `json:"added"`
	Changed   []string `json:"changed"`
	Expires   int64    `json:"expires"`
	plan      plan
	epoch     uint64
}

func (p *loginProcess) snapshot() LoginScreen {
	p.mu.Lock()
	defer p.mu.Unlock()
	view := p.screen
	view.Output = strings.ToValidUTF8(view.Output, "")
	return view
}
func (p *loginProcess) write(input string) error {
	if len(input) == 0 || len(input) > 4096 || strings.ContainsRune(input, 0) {
		return ErrDenied
	}
	p.mu.Lock()
	if p.screen.Exit != nil || p.screen.Cancelled {
		p.mu.Unlock()
		return ErrStale
	}
	p.mu.Unlock()
	if _, err := io.WriteString(p.proc, input); err != nil {
		return ErrClosed
	}
	return nil
}

func (p *loginProcess) stop() {
	p.mu.Lock()
	if p.screen.Exit != nil || p.screen.Cancelled {
		p.mu.Unlock()
		return
	}
	p.screen.Cancelled = true
	p.screen.Output = ""
	p.mu.Unlock()
	p.proc.Kill()
}

func (r *run) cancelLogin() {
	r.loginMu.Lock()
	defer r.loginMu.Unlock()
	if r.login != nil {
		r.login.stop()
	}
	r.loginReview = nil
}

func (p *loginProcess) read() {
	buf := make([]byte, 4096)
	var state byte
	for {
		n, err := p.proc.Read(buf)
		var text bytes.Buffer
		// Treat PTY bytes as untrusted text. Consume CSI and OSC sequences
		// across frame boundaries. Never pass them to a terminal emulator.
		for _, b := range buf[:n] {
			switch state {
			case 0:
				if b == 27 {
					state = 1
				} else if b >= 32 && b != 127 || b == '\n' || b == '\t' {
					text.WriteByte(b)
				}
			case 1:
				switch b {
				case '[':
					state = 2
				case ']', 'P', '_', '^':
					state = 3
				default:
					state = 0
				}
			case 2:
				if b >= 64 && b <= 126 {
					state = 0
				}
			case 3:
				if b == 7 {
					state = 0
				} else if b == 27 {
					state = 4
				}
			case 4:
				if b == '\\' {
					state = 0
				} else {
					state = 3
				}
			}
		}
		p.mu.Lock()
		if !p.screen.Cancelled {
			p.screen.Output += text.String()
			if len(p.screen.Output) > 32768 {
				p.screen.Output = strings.ToValidUTF8(p.screen.Output[len(p.screen.Output)-32768:], "")
				p.screen.Truncated = true
			}
		}
		p.mu.Unlock()
		if err != nil {
			return
		}
	}
}

func terminalDelta(base plan, m AuthMethod, win bool) (Launch, []string, []string, error) {
	if m.Type != "terminal" {
		return Launch{}, nil, nil, ErrDenied
	}
	spec := base.spec
	spec.Args = append(slices.Clone(spec.Args), m.Args...)
	spec.Env = maps.Clone(spec.Env)
	if spec.Env == nil {
		spec.Env = map[string]string{}
	}
	normalize := func(k string) string {
		if win {
			return strings.ToUpper(k)
		}
		return k
	}
	existing := map[string]string{}
	for k := range spec.Env {
		existing[normalize(k)] = k
	}
	var added, changed []string
	seen := map[string]bool{}
	for _, k := range sortedMap(m.env) {
		key := normalize(k)
		if seen[key] {
			return Launch{}, nil, nil, ErrDenied
		}
		seen[key] = true
		if old, ok := existing[key]; ok {
			changed = append(changed, k)
			delete(spec.Env, old)
		} else {
			added = append(added, k)
		}
		spec.Env[k] = m.env[k]
	}
	return spec, added, changed, nil
}

func (m *Manager) reviewTerminal(v Viewer, actor, id string, epoch uint64) (LoginReview, error) {
	r, e := m.accountOwner(v, actor)
	if e != nil {
		return LoginReview{}, e
	}
	c := r.process.conn
	c.mu.Lock()
	methods := c.auth.methods
	allowed := c.features.TerminalLogin && !c.auth.pinned && !c.auth.blocked && !c.auth.busy && c.auth.epoch == epoch
	c.mu.Unlock()
	if !allowed {
		return LoginReview{}, ErrDenied
	}
	i := slices.IndexFunc(methods, func(item AuthMethod) bool { return item.ID == id && item.Type == "terminal" })
	if i < 0 {
		return LoginReview{}, ErrDenied
	}
	spec, added, changed, e := terminalDelta(r.profile, methods[i], runtime.GOOS == "windows")
	if e != nil {
		return LoginReview{}, e
	}
	if e := rollout.Check(rollout.Launch, spec.Profile, spec.source); e != nil {
		return LoginReview{}, e
	}
	p, e := prepare(spec)
	if e != nil || p.review.SHA256 != r.profile.review.SHA256 {
		return LoginReview{}, ErrStale
	}
	d := LoginReview{ID: rand.Text(), Program: spec.Program, Digest: p.review.SHA256, Directory: spec.Workspace, Args: spec.Args,
		Added: added, Changed: changed, Expires: m.cfg.Now().Add(time.Minute).UnixMilli(), plan: p, epoch: epoch}
	r.loginMu.Lock()
	r.loginReview = &d
	r.loginMu.Unlock()
	return d, nil
}

func (m *Manager) startTerminal(v Viewer, actor, id string) error {
	r, e := m.accountOwner(v, actor)
	if e != nil {
		return e
	}
	r.loginMu.Lock()
	defer r.loginMu.Unlock()
	d := r.loginReview
	r.loginReview = nil
	if d == nil || id != d.ID || m.cfg.Now().UnixMilli() >= d.Expires {
		return ErrStale
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.pinned || c.auth.blocked || c.auth.epoch != d.epoch || c.auth.busy || r.ctx.Err() != nil {
		return ErrStale
	}
	if e := rollout.Check(rollout.Launch, d.plan.spec.Profile, d.plan.spec.source); e != nil {
		return e
	}
	if d.plan.recheck() != nil {
		return ErrStale
	}
	sum, e := fingerprint(d.Program, d.plan.binary)
	if e != nil || sum != d.Digest {
		return ErrStale
	}
	env := make([]string, 0, len(d.plan.spec.Env))
	for _, k := range d.plan.review.EnvNames {
		env = append(env, k+"="+d.plan.spec.Env[k])
	}
	proc, e := term.StartPrivate(d.Program, d.Args, d.Directory, env)
	if e != nil {
		return ErrLaunch
	}
	c.auth.busy = true
	p := &loginProcess{proc: proc, end: make(chan struct{})}
	r.login = p
	go p.read()
	stop := context.AfterFunc(r.ctx, p.stop)
	timer := time.AfterFunc(10*time.Minute, p.stop)
	go func() {
		code := p.proc.Wait()
		stop()
		timer.Stop()
		p.mu.Lock()
		p.screen.Exit = &code
		cancelled := p.screen.Cancelled
		p.mu.Unlock()
		p.proc.Close()
		c.mu.Lock()
		c.auth.busy = false
		if code == 0 && !cancelled {
			c.auth.blocked = true
		}
		c.mu.Unlock()
		close(p.end)
	}()
	return nil
}

func (m *Manager) writeTerminal(v Viewer, actor, text string) error {
	r, e := m.accountOwner(v, actor)
	if e != nil {
		return e
	}
	r.loginMu.Lock()
	p := r.login
	r.loginMu.Unlock()
	if p == nil {
		return ErrStale
	}
	return p.write(text)
}

func (m *Manager) accountSession(ctx context.Context, v Viewer, a Authority, epoch uint64) (any, error) {
	if e := m.bindAccount(v, a.Actor, epoch); e != nil {
		return nil, e
	}
	if owner, e := m.accountOwner(v, a.Actor); e != nil {
		return nil, e
	} else if owner.needsMCP() {
		return map[string]bool{"mcp": true}, nil
	}
	if a.Purpose == "history" {
		return map[string]bool{"directory": true}, nil
	}
	session, e := m.createSession(ctx, v, a)
	if e != nil {
		return nil, e
	}
	return map[string]any{"session": session}, nil
}
