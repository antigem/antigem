package acp

import (
	"context"
	"crypto/rand"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/acp/internal/rollout"
)

// This vault is deliberately ephemeral and private to one bridge. A persistent
// credential provider can bind the same scoped references after authentication.
type profileSecret struct {
	Profile string `json:"profile"`
	Account string `json:"account"`
	Alias   string `json:"alias"`
	Value   string `json:"value,omitempty"`
	Remove  bool   `json:"remove,omitempty"`
}
type profileService struct {
	mu      sync.Mutex
	secrets map[[3]string][2]string
	closed  bool
}

func (p *profileService) clear() {
	p.mu.Lock()
	defer p.mu.Unlock()
	clear(p.secrets)
	p.closed = true
}

func (p *profileService) bind(secret *profileSecret) error {
	if p.closed || secret == nil || !aliasPattern.MatchString(secret.Profile) || secret.Profile == "fixture" ||
		!aliasPattern.MatchString(secret.Account) || !aliasPattern.MatchString(secret.Alias) ||
		len(secret.Value) > 16384 || strings.ContainsRune(secret.Value, 0) || secret.Remove != (secret.Value == "") {
		return ErrDenied
	}
	if p.secrets == nil {
		p.secrets = map[[3]string][2]string{}
	}
	key := [3]string{secret.Profile, secret.Account, secret.Alias}
	if secret.Remove {
		delete(p.secrets, key)
		return nil
	}
	if _, exists := p.secrets[key]; !exists && len(p.secrets) >= 512 {
		return ErrCapacity
	}
	p.secrets[key] = [2]string{secret.Value, rand.Text()}
	return nil
}

func (p *profileService) getSecret(profile, account, alias string) (string, string, bool) {
	binding, ok := p.secrets[[3]string{profile, account, alias}]
	return binding[0], binding[1], ok
}

func (m *Manager) invalidateProfile(id string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for key, p := range m.proposals {
		if p.plan.spec.Profile == id {
			delete(m.proposals, key)
		}
	}
}

// Profile reviews, credential rotation and admission share a fence. Other
// agents can still dispatch, answer, detach or stop during a connection test.
func (s *Local) profileAction(ctx context.Context, op string, q localRequest) (any, error) {
	m, err := s.open()
	if err != nil {
		return nil, err
	}
	p := &s.profiles
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || ctx.Err() != nil {
		return nil, ErrStale
	}
	if op == "profile_secret" {
		if !q.Trust {
			return nil, ErrDenied
		}
		if e := p.bind(q.Secret); e != nil {
			return nil, e
		}
		m.revokeRelated(&run{grant: Authority{Profile: q.Secret.Profile, Account: q.Secret.Account}})
		return struct{}{}, nil
	}
	if q.Input == nil || q.Secret != nil {
		return nil, ErrDenied
	}
	if op == "profile_invalidate" {
		if !aliasPattern.MatchString(q.Input.ID) || q.Input.ID == "fixture" {
			return nil, ErrDenied
		}
		m.invalidateProfile(q.Input.ID)
		return struct{}{}, nil
	}
	host := profileHost{OS: runtime.GOOS, CPU: runtime.GOARCH, Home: filepath.Dir(filepath.Dir(s.cfg.State)),
		Data: filepath.Join(s.cfg.State, "data", hashKey(q.Input.ID)), Host: m.journal.host, Environment: os.LookupEnv, Secret: p.getSecret}
	out, spec, err := resolveProfile(host, *q.Input)
	if err != nil {
		return nil, err
	}
	if runtime.GOOS == "android" && spec.Env["HOME"] == host.Data &&
		spec.Program == filepath.Join(os.Getenv("PREFIX"), "bin", "proot-distro") {
		// PRoot treats a colon as a different binding destination.
		if strings.ContainsAny(q.Input.Project, ":!\r\n") {
			out.Issues = append(out.Issues, profileIssue{Code: "invalid_bind_path", Field: "project"})
			out.Fingerprint = ""
		}
		spec.privateHome = host.Data
	}
	if len(out.Issues) == 0 && rollout.Check(rollout.Launch, spec.Profile, spec.source) != nil {
		out.Issues = append(out.Issues, profileIssue{Code: "release_held", Field: "program"})
		out.Fingerprint = ""
	}
	if out.Protocol.Preferred == 2 && previewDisabled() {
		out.Issues = append(out.Issues, profileIssue{Code: "preview_disabled", Field: "protocol"})
		out.Fingerprint = ""
	}
	var lease *os.File
	defer func() {
		if lease != nil {
			lease.Close()
		}
	}()
	history := op == "profile_history_review" || op == "profile_history"
	chat := history || op == "profile_chat_review" || op == "profile_start"
	if len(out.Issues) == 0 && out.Managed != "" {
		v, l, err := s.installer.Lease(ctx, q.Input.ID, out.Managed, chat)
		if err != nil {
			return nil, err
		}
		lease = l
		spec.source = rollout.Release{Origin: v.Source.Origin, ID: v.Source.ID, Version: v.Source.Version}
		if v.Program != out.Program || v.Source.Kind != out.Runtime {
			return nil, ErrStale
		}
		spec.Args = append(v.Prefix, spec.Args...)
		out.Args = spec.Args
		parts := []string{quoteToken(spec.Program, runtime.GOOS == "windows")}
		for _, arg := range out.Args {
			parts = append(parts, quoteToken(arg, runtime.GOOS == "windows"))
		}
		out.Illustration = strings.Join(parts, " ")
		out.Fingerprint = hashKey(out.Fingerprint, v.Build, v.Stamp.Digest, v.Lock, v.Program)
		spec.Settings = &out
	} else if len(out.Issues) == 0 && within(s.cfg.State, spec.Program) {
		return nil, ErrDenied
	}
	if len(out.Issues) == 0 {
		if _, e := inspect(spec.Program, false); e != nil {
			out.Issues = append(out.Issues, profileIssue{Code: "executable_unavailable", Field: "program"})
		}
		if _, e := inspect(spec.Workspace, true); e != nil || within(spec.Workspace, s.cfg.State) || within(s.cfg.State, spec.Workspace) {
			out.Issues = append(out.Issues, profileIssue{Code: "workspace_unavailable", Field: "cwd"})
		}
		for _, path := range out.Roots {
			if _, e := inspect(path, true); e != nil || within(path, s.cfg.State) || within(s.cfg.State, path) {
				out.Issues = append(out.Issues, profileIssue{Code: "root_unavailable", Field: "roots"})
				break
			}
		}
		if len(out.Issues) > 0 {
			out.Fingerprint = ""
		}
	}
	if op == "profile_preflight" {
		out.BridgeVersion = m.cfg.Version
		return out, nil
	}
	if len(out.Issues) > 0 || out.Fingerprint == "" || q.Fingerprint != out.Fingerprint {
		return nil, ErrStale
	}
	a := Authority{Actor: localActor, Profile: spec.Profile, Revision: spec.Revision, Account: spec.Account,
		Context: context.Background(), Workspace: spec.Workspace, Launch: true, Write: false, Decide: false,
		Fingerprint: out.Fingerprint, Purpose: "initialize"}
	options := op == "profile_options" || op == "profile_options_review"
	if options {
		a.Purpose = "options"
	}
	spec.Features.BooleanOptions = chat || options
	if chat {
		spec.Features.Terminal = out.Policies["terminal"] && terminalSupported()
		spec.Features.FilesRead = out.Policies["filesRead"]
		spec.Features.FilesWrite = out.Policies["filesWrite"]
		spec.Features.Forms = out.Policies["questions"]
		spec.Features.Children = out.Policies["children"]
		spec.Features.Plans = true
		spec.Features.Notices = true
		spec.Features.Compaction = true
		spec.Features.TerminalLogin = true
		spec.Features.URLs = true
		a.Purpose = "chat"
		if history {
			a.Purpose = "history"
		}
		a.Write = true
		a.Decide = true
	}
	switch op {
	case "profile_review", "profile_chat_review", "profile_history_review", "profile_options_review":
		return m.Review(a, q.Chat, spec)
	case "profile_test", "profile_start", "profile_history", "profile_options":
		if !q.Trust {
			return nil, ErrDenied
		}
		limit := 30 * time.Second
		if seconds := out.Timeouts["startup"]; seconds > 0 {
			// Slow Android runtimes can use the profile's reviewed startup
			// allowance. Keep the normal deadline for unspecified profiles.
			if runtime.GOOS == "android" {
				limit = time.Duration(min(seconds, timeoutBounds["startup"])) * time.Second
			} else {
				limit = min(limit, time.Duration(seconds)*time.Second)
			}
		}
		run, cancel := context.WithTimeout(ctx, limit)
		defer cancel()
		a.lease = lease
		b, peer, e := m.Start(run, a, q.Review, true)
		if e != nil {
			return nil, e
		}
		lease = nil // transferred to the admitted run until process exit
		if chat {
			viewer, e := m.Attach(b, a.Actor)
			var session string
			if e == nil {
				var account AccountView
				var pending bool
				account, pending, e = m.initialAccount(run, viewer, a)
				if e == nil && pending {
					return map[string]any{"viewer": viewer, "version": peer.Version, "account": account}, nil
				}
			}
			if e == nil && out.Policies["mcp"] {
				return map[string]any{"viewer": viewer, "version": peer.Version, "mcp": true}, nil
			}
			if e == nil && history {
				return map[string]any{"viewer": viewer, "version": peer.Version, "directory": true}, nil
			}
			if e == nil {
				session, e = m.createSession(ctx, viewer, a)
			}
			if e != nil {
				stop, done := context.WithTimeout(context.Background(), 5*time.Second)
				defer done()
				_ = m.Stop(stop, b, a.Actor)
				return nil, e
			}
			return map[string]any{"viewer": viewer, "version": peer.Version, "session": session}, nil
		}
		if options {
			stop, done := context.WithTimeout(context.Background(), 35*time.Second)
			defer done()
			defer m.Stop(stop, b, a.Actor)
			m.mu.Lock()
			owner, e := m.access(b, a.Actor)
			m.mu.Unlock()
			if e != nil {
				return nil, e
			}
			list, e := querySettings(run, owner.process.conn, spec, "")
			if e != nil {
				return nil, e
			}
			return map[string]any{"version": peer.Version, "options": list}, nil
		}
		stop, done := context.WithTimeout(context.Background(), 5*time.Second)
		defer done()
		if e = m.Stop(stop, b, a.Actor); e != nil {
			return nil, e
		}
		if out.Managed != "" {
			if e = s.installer.MarkTested(ctx, q.Input.ID, out.Managed, out.Fingerprint); e != nil {
				return nil, e
			}
		}
		return map[string]any{"initialized": true, "version": peer.Version}, nil
	}
	return nil, ErrDenied
}
