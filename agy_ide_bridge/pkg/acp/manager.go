package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"gemini-server/pkg/acp/internal/rollout"
	"github.com/google/uuid"
)

// Authority is issued inside the host. It is never deserialized from an
// agent, a prompt or a viewer request. Revocation also cancels live runs.
type Authority struct {
	lease                              *os.File
	Actor, Profile, Account, Workspace string
	Revision                           uint64
	Fingerprint, Purpose               string
	Context                            context.Context
	Launch, Write, Decide              bool
}

func (a Authority) permits(p Launch) bool {
	return a.Context != nil && a.Context.Err() == nil && a.Actor != "" && a.Profile == p.Profile && a.Account == p.Account && a.Workspace == p.Workspace && a.Revision == p.Revision &&
		(p.Settings == nil && a.Fingerprint == "" || p.Settings != nil && p.Settings.Fingerprint == a.Fingerprint && a.Fingerprint != "")
}

type ManagerOptions struct {
	MCPAddress, MCPHome    string
	State, Version         string
	Full                   bool
	Limits                 Limits
	Maximum                int
	Heartbeat, Idle, Grace time.Duration
	Now                    func() time.Time
}

func LocalOptions(dir, version string) ManagerOptions {
	return ManagerOptions{State: dir, Version: version, Full: true, Limits: DefaultLimits(), Maximum: 6, Heartbeat: 90 * time.Second, Idle: 30 * time.Minute, Grace: time.Second, Now: time.Now}
}

type proposal struct {
	actor, chat string
	grant       Authority
	plan        plan
}

type Manager struct {
	reports   *reportStore
	mu        sync.Mutex
	cfg       ManagerOptions
	journal   *Journal
	proposals map[string]proposal
	jobs      map[string]*run
	closed    bool
	all       sync.WaitGroup
}

type run struct {
	remoteWriter               atomic.Bool
	shared                     *sharedConversation
	assignmentPlan             *assignmentPlan
	assignment                 *assignmentRun
	mcp                        mcpBook
	undo                       map[string]*fileProposal
	changedFiles               map[string]string
	contextSent                bool
	writer                     string
	management                 bool
	opening                    string
	setup                      sessionSetup
	pages                      *sessionPages
	closedSession              bool
	profile                    plan
	loginMu                    sync.Mutex
	login                      *loginProcess
	loginReview                *LoginReview
	dialect                    int
	session, turn              string
	blocked                    bool
	owner, chat, claim, secret string
	grant                      Authority
	root                       os.FileInfo
	cancel                     context.CancelFunc
	ctx                        context.Context
	process                    *process
	views                      map[string]time.Time
	last                       time.Time
	completed                  chan struct{}
	result                     error
}

// Binding is a capability for exactly one running session generation.
type Binding struct {
	Chat       string `json:"chat"`
	Generation string `json:"generation"`
	Secret     string `json:"secret"`
}
type Viewer struct {
	Binding
	Lease string `json:"lease"`
}

func NewManager(config ManagerOptions) (*Manager, error) {
	if !config.Full || config.Version == "" || !config.Limits.valid() || config.Maximum < 1 || config.Maximum > 32 || config.Heartbeat <= 0 || config.Idle <= 0 || config.Grace <= 0 || config.Now == nil {
		return nil, ErrDenied
	}
	journal, err := openJournal(config.State)
	if err != nil {
		return nil, err
	}
	return &Manager{cfg: config, journal: journal, proposals: map[string]proposal{}, jobs: map[string]*run{}}, nil
}

func within(base, path string) bool {
	rel, e := filepath.Rel(base, path)
	return e == nil && rel != ".." && !strings.HasPrefix(rel, ".."+string(filepath.Separator))
}

func (m *Manager) Review(a Authority, chat string, s Launch) (Review, error) {
	if !a.Launch || !a.permits(s) || chat == "" || len(chat) > 256 || within(s.Workspace, m.cfg.State) || within(m.cfg.State, s.Workspace) {
		return Review{}, ErrDenied
	}
	if err := rollout.Check(rollout.Launch, s.Profile, s.source); err != nil {
		return Review{}, err
	}
	p, e := prepare(s)
	if e != nil {
		return Review{}, e
	}
	for path := range p.additional {
		if within(path, m.cfg.State) || within(m.cfg.State, path) {
			return Review{}, ErrDenied
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.closed || !a.permits(s) {
		return Review{}, ErrDenied
	}
	now := m.cfg.Now()
	for id, review := range m.proposals {
		if review.plan.review.Expires <= now.UnixMilli() {
			delete(m.proposals, id)
		}
	}
	if len(m.proposals) >= 32 {
		return Review{}, ErrCapacity
	}
	p.review.ID = rand.Text()
	p.review.Host = m.journal.host
	p.review.Chat = chat
	p.review.Dialect = 1
	if s.Preference != Stable {
		p.review.Dialect = 2
	}
	p.review.WorkspaceID = hashKey(s.Workspace)
	p.review.Expires = now.Add(time.Minute).UnixMilli()
	m.proposals[p.review.ID] = proposal{a.Actor, chat, a, p}
	review := p.review
	review.EnvNames = slices.Clone(review.EnvNames)
	review.Args = slices.Clone(review.Args)
	return review, nil
}

func (m *Manager) admit(a Authority, review string, trust bool) (*run, plan, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	var empty plan
	pending, ok := m.proposals[review]
	if !ok || m.closed || !trust || !a.Launch || !a.permits(pending.plan.spec) ||
		pending.actor != a.Actor || pending.grant.Context.Err() != nil ||
		pending.grant.Context.Done() != a.Context.Done() ||
		pending.grant.Purpose != a.Purpose || pending.grant.Write != a.Write || pending.grant.Decide != a.Decide {
		return nil, empty, ErrDenied
	}
	delete(m.proposals, review)
	s := pending.plan.spec
	if err := rollout.Check(rollout.Launch, s.Profile, s.source); err != nil {
		return nil, empty, err
	}
	now := m.cfg.Now()
	if pending.plan.review.Expires <= now.UnixMilli() {
		return nil, empty, ErrStale
	}
	if m.jobs[pending.chat] != nil {
		return nil, empty, ErrConflict
	}
	for _, active := range m.jobs {
		if active.assignment == nil || !active.assignmentWrites() {
			continue
		}
		roots := []string{s.Workspace}
		if s.Settings != nil {
			roots = append(roots, s.Settings.Roots...)
		}
		for _, current := range append([]string{active.grant.Workspace}, active.roots()...) {
			for _, path := range roots {
				if within(current, path) || within(path, current) {
					return nil, empty, ErrWorkspaceConflict
				}
			}
		}
	}
	if len(m.jobs) >= m.cfg.Maximum {
		return nil, empty, ErrCapacity
	}
	claim := uuid.NewString()
	if e := m.journal.claim(hashKey(pending.chat), claim); e != nil {
		return nil, empty, e
	}
	ctx, cancel := context.WithCancel(a.Context)
	r := &run{
		owner: hashKey(a.Actor, pending.chat, s.Profile, s.Account, s.Workspace), chat: pending.chat, claim: claim,
		profile: pending.plan, secret: rand.Text(), ctx: ctx, cancel: cancel, grant: a, root: pending.plan.root, views: map[string]time.Time{},
		last: now, completed: make(chan struct{}),
	}
	m.jobs[r.chat] = r
	m.all.Add(1)
	return r, pending.plan, nil
}

func (m *Manager) Start(ctx context.Context, a Authority, review string, trust bool) (Binding, Peer, error) {
	if ctx.Err() != nil {
		return Binding{}, Peer{}, ctx.Err()
	}
	r, p, err := m.admit(a, review, trust)
	if err != nil {
		return Binding{}, Peer{}, err
	}
	abort := context.AfterFunc(ctx, r.cancel)
	defer abort()
	limits := m.cfg.Limits
	if opts := p.spec.Settings; opts != nil {
		if seconds := opts.Timeouts["callback"]; seconds > 0 {
			limits.Decision = time.Duration(seconds) * time.Second
		}
		if seconds := opts.Timeouts["total"]; seconds > 0 {
			limits.Call = time.Duration(seconds) * time.Second
		}
	}
	proc, err := startProcess(r.ctx, p, limits)
	if err != nil {
		m.retire(r, nil)
		return Binding{}, Peer{}, err
	}
	proc.conn.mu.Lock()
	proc.conn.managed = true
	proc.conn.mu.Unlock()
	m.mu.Lock()
	r.process = proc
	m.mu.Unlock()
	go m.watch(r)
	handshake := r.ctx
	if opts := p.spec.Settings; opts != nil {
		if seconds := opts.Timeouts["initialize"]; seconds > 0 {
			var end context.CancelFunc
			handshake, end = context.WithTimeout(r.ctx, time.Duration(seconds)*time.Second)
			defer end()
		}
	}
	peer, err := proc.conn.Initialize(handshake, p.spec.Preference, p.spec.Features, m.cfg.Version)
	if err != nil || ctx.Err() != nil || r.ctx.Err() != nil {
		r.cancel()
		if err == nil {
			err = ErrStale
		}
		return Binding{}, Peer{}, err
	}
	proc.conn.mu.Lock()
	proc.conn.onAccountChange = func() { m.revokeRelated(r) }
	proc.conn.mu.Unlock()
	m.mu.Lock()
	r.dialect = peer.Version
	m.mu.Unlock()
	return Binding{r.chat, proc.conn.Generation(), r.secret}, peer, nil
}

func (m *Manager) retire(r *run, err error) {
	r.cancel()
	r.cancelLogin()
	r.loginMu.Lock()
	login := r.login
	r.loginMu.Unlock()
	if login != nil {
		select {
		case <-login.end:
		case <-time.After(5 * time.Second):
			if err == nil {
				err = ErrUnsettled
			}
		}
	}
	if r.grant.lease != nil {
		_ = r.grant.lease.Close()
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if err == nil {
		err = m.journal.release(hashKey(r.chat), r.claim)
	}
	r.result = err
	delete(m.jobs, r.chat)
	close(r.completed)
	m.all.Done()
}

func (m *Manager) watch(r *run) {
	interval := min(m.cfg.Heartbeat, m.cfg.Idle, time.Minute)
	timer := time.NewTicker(interval)
	defer timer.Stop()
	for {
		select {
		case <-r.ctx.Done():
		case <-r.process.conn.Done():
		case <-r.process.exited:
			// Drain trailing notifications before closing our private endpoints.
			select {
			case <-r.process.conn.Done():
			case <-time.After(m.cfg.Grace):
			}
		case <-timer.C:
			m.mu.Lock()
			now := m.cfg.Now()
			for k, expiry := range r.views {
				if !expiry.After(now) {
					delete(r.views, k)
				}
			}
			expire := len(r.views) == 0 && !now.Before(r.last.Add(m.cfg.Idle))
			m.mu.Unlock()
			if !expire {
				continue
			}
			snap := r.process.conn.Snapshot()
			if snap.Dialect == 2 || snap.Metrics.Pending > 0 || snap.Metrics.Callbacks > 0 || r.process.conn.hasTerminals() || r.process.conn.branchWork() {
				continue
			}
		}
		r.cancel()
		m.retire(r, r.process.shutdown(m.cfg.Grace))
		return
	}
}

// All accessors require this process generation and the original actor.
// A user-supplied profile name or a valid external session ID is insufficient.
func (m *Manager) access(b Binding, actor string) (*run, error) {
	r := m.jobs[b.Chat]
	if m.closed || r == nil || r.ctx.Err() != nil || r.grant.Actor != actor || r.process == nil || r.secret != b.Secret || r.process.conn.Generation() != b.Generation {
		return nil, ErrStale
	}
	return r, nil
}
func (m *Manager) Attach(b Binding, actor string) (Viewer, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.attachLocked(b, actor)
}
func (m *Manager) attachLocked(b Binding, actor string) (Viewer, error) {
	r, e := m.access(b, actor)
	if e != nil {
		return Viewer{}, e
	}
	if r.process.conn.accountView().Blocked {
		return Viewer{}, ErrAccount
	}
	for k, until := range r.views {
		if !until.After(m.cfg.Now()) {
			delete(r.views, k)
		}
	}
	if len(r.views) >= 8 {
		return Viewer{}, ErrCapacity
	}
	key := rand.Text()
	r.last = m.cfg.Now()
	if !r.views[r.writer].After(r.last) {
		r.writer = key
	}
	r.views[key] = r.last.Add(m.cfg.Heartbeat)
	return Viewer{b, key}, nil
}
func (m *Manager) viewer(v Viewer, actor string) (*run, error) {
	r, e := m.access(v.Binding, actor)
	if e != nil {
		return nil, e
	}
	now := m.cfg.Now()
	if !r.views[v.Lease].After(now) {
		delete(r.views, v.Lease)
		if r.writer == v.Lease {
			r.writer = ""
		}
		return nil, ErrStale
	}
	r.last = now
	r.views[v.Lease] = now.Add(m.cfg.Heartbeat)
	return r, nil
}
func (m *Manager) Heartbeat(v Viewer, actor string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	_, err := m.viewer(v, actor)
	return err
}
func (m *Manager) Detach(v Viewer, actor string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, err := m.viewer(v, actor)
	if err != nil {
		return err
	}
	delete(r.views, v.Lease)
	if r.writer == v.Lease {
		r.writer = ""
	}
	return nil
}
func (m *Manager) Snapshot(v Viewer, actor string) (Snapshot, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return Snapshot{}, e
	}
	return r.process.conn.Snapshot(), nil
}
func (m *Manager) Events(ctx context.Context, v Viewer, actor string, after Cursor) ([]Event, error) {
	m.mu.Lock()
	r, e := m.viewer(v, actor)
	m.mu.Unlock()
	if e != nil {
		return nil, e
	}
	rows, e := r.process.conn.Next(ctx, after, 32)
	if e != nil {
		return nil, e
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if _, e = m.viewer(v, actor); e != nil {
		return nil, e
	}
	return rows, nil
}

func (m *Manager) Stop(ctx context.Context, b Binding, actor string) error {
	m.mu.Lock()
	r, e := m.access(b, actor)
	if e == nil {
		r.cancel()
	}
	m.mu.Unlock()
	if e != nil {
		return e
	}
	select {
	case <-ctx.Done():
		return ErrUnsettled
	case <-r.completed:
		return r.result
	}
}

func (m *Manager) Close() error {
	m.mu.Lock()
	m.closed = true
	clear(m.proposals)
	for _, r := range m.jobs {
		r.cancel()
	}
	m.mu.Unlock()
	m.all.Wait()
	m.mu.Lock()
	if m.reports != nil {
		m.reports.close()
		m.reports = nil
	}
	m.mu.Unlock()
	return m.journal.db.Close()
}

// dispatch is private: only typed, reviewed operations call this method.
// The durable nonce is independent of the peer's RPC ID.
func (m *Manager) dispatch(ctx context.Context, v Viewer, actor, nonce, method string, params jsontext.Value) (jsontext.Value, error) {
	if nonce == "" || len(nonce) > 256 {
		return nil, ErrDenied
	}
	m.mu.Lock()
	r, err := m.viewer(v, actor)
	if err == nil {
		if v.Lease != r.writer || !r.grant.Write || !r.workspaceCurrent() {
			err = ErrDenied
		} else {
			err = m.journal.reserve(r.owner, nonce, hashKey(method, string(params)))
			if err == nil {
				m.all.Add(1)
			}
		}
	}
	m.mu.Unlock()
	if err != nil {
		return nil, err
	}
	defer m.all.Done()
	result, err := r.process.conn.Do(ctx, Command{ContractVersion, v.Generation, method, params})
	var unknown *Unconfirmed
	if errors.As(err, &unknown) {
		return nil, err
	}
	state := "response"
	if err != nil {
		state = "failed"
	}
	if method == "session/cancel" && err == nil {
		state = "requested"
	}
	if m.journal.settle(r.owner, nonce, state) != nil {
		return nil, ErrUnsettled
	}
	return result, err
}

func (r *run) workspaceCurrent() bool {
	info, err := inspect(r.grant.Workspace, true)
	return err == nil && os.SameFile(info, r.root) && r.profile.rootsCurrent() && r.ctx.Err() == nil
}

func (m *Manager) receipt(v Viewer, actor, nonce string) (string, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return "", e
	}
	return m.journal.receipt(r.owner, nonce)
}
