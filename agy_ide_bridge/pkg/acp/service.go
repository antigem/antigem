package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/acp/internal/install"
	"gemini-server/pkg/acp/internal/rollout"
)

// Local is mounted behind the bridge's existing authenticated local channel.
// Review typed profile settings in a separate operation before executing.
// Never accept an RPC method or actor ID. Open state only after discovery.
type Local struct {
	assistant agentController
	link      linkControl
	mu        sync.Mutex
	cfg       ManagerOptions
	directory string
	manager   *Manager
	closed    bool
	profiles  profileService
	installer *install.Store
}

const localActor = "local-operator"

func NewLocal(home, version string, full bool) *Local {
	root := filepath.Join(home, ".antigem_bridge")
	cfg := LocalOptions(filepath.Join(root, "acp"), version)
	cfg.Full = full
	cfg.MCPHome = home
	return &Local{cfg: cfg, directory: filepath.Join(root, "acp-example")}
}

func (s *Local) open() (*Manager, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed || !s.cfg.Full {
		return nil, ErrDenied
	}
	if s.manager == nil {
		if os.MkdirAll(s.directory, 0700) != nil {
			return nil, ErrStorage
		}
		m, e := NewManager(s.cfg)
		if e != nil {
			return nil, e
		}
		s.manager = m
		s.installer = install.New(s.cfg.State)
	}
	return s.manager, nil
}
func (s *Local) Close() error {
	s.link.shutdown()
	s.mu.Lock()
	s.closed = true
	s.profiles.clear()
	if s.installer != nil {
		s.installer.Stop()
	}
	m := s.manager
	s.mu.Unlock()
	if m != nil {
		return m.Close()
	}
	return nil
}

type localRequest struct {
	Assistant    *managerExchange  `json:"assistant,omitzero"`
	Display      displayRule       `json:"display,omitzero"`
	Link         LinkAction        `json:"link,omitzero"`
	Assignment   AssignmentRequest `json:"assignment,omitzero"`
	MCP          MCPRequest        `json:"mcp,omitzero"`
	Job          TerminalAction    `json:"job,omitzero"`
	File         FileAction        `json:"file,omitzero"`
	Answer       DecisionReply     `json:"answer,omitzero"`
	Blocks       []jsontext.Value  `json:"blocks,omitempty"`
	Control      ControlRequest    `json:"control,omitzero"`
	Session      SessionRequest    `json:"session,omitzero"`
	MethodID     string            `json:"methodId,omitempty"`
	AccountEpoch uint64            `json:"accountEpoch,omitempty"`
	Installation *install.Request  `json:"installation,omitzero"`
	Input        *ProfileInput     `json:"input,omitzero"`
	Fingerprint  string            `json:"fingerprint,omitempty"`
	Secret       *profileSecret    `json:"secret,omitzero"`
	Dialect      int               `json:"dialect,omitempty"`
	Contract     int               `json:"contract"`
	Chat         string            `json:"chat,omitempty"`
	Review       string            `json:"review,omitempty"`
	Trust        bool              `json:"trust,omitempty"`
	Viewer       Viewer            `json:"viewer,omitempty"`
	Nonce        string            `json:"nonce,omitempty"`
	Text         string            `json:"text,omitempty"`
	Ticket       string            `json:"ticket,omitempty"`
	Choice       string            `json:"choice,omitempty"`
	After        Cursor            `json:"after,omitempty"`
}

func (s *Local) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json")
	fail := func(status int, code string) {
		w.WriteHeader(status)
		w.Write(encode(map[string]string{"error": code}))
	}
	address, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil || !net.ParseIP(address).IsLoopback() || len(r.Header.Values("Origin")) > 0 ||
		len(r.Header.Values("Forwarded")) > 0 || len(r.Header.Values("X-Forwarded-For")) > 0 ||
		r.URL.RawQuery != "" || r.Method != http.MethodPost || !s.cfg.Full {
		fail(403, "denied")
		return
	}
	limit := int64(2 << 20)
	if r.URL.Path == "/api/acp/prompt" {
		limit = 4 << 20
	}
	b, err := io.ReadAll(http.MaxBytesReader(w, r.Body, limit))
	var input localRequest
	if err != nil || !validJSON(b) || json.Unmarshal(b, &input, json.RejectUnknownMembers(true)) != nil || input.Contract != ContractVersion {
		fail(400, "invalid_request")
		return
	}
	op, found := strings.CutPrefix(r.URL.Path, "/api/acp/")
	if !found {
		fail(404, "unsupported")
		return
	}
	result, err := s.operate(r.Context(), op, input)
	if err != nil {
		switch {
		case errors.Is(err, rollout.ErrHeld):
			fail(409, "release_held")
		case errors.Is(err, install.ErrUnsafe), errors.Is(err, install.ErrPolicy):
			fail(403, "installation_policy")
		case errors.Is(err, install.ErrBusy):
			fail(409, "installation_busy")
		case errors.Is(err, install.ErrSpace):
			fail(507, "installation_space")
		case errors.Is(err, install.ErrIntegrity):
			fail(409, "installation_integrity")
		case errors.Is(err, install.ErrRuntime):
			fail(409, "installation_runtime")
		case errors.Is(err, install.ErrStale):
			fail(409, "installation_stale")
		case errors.Is(err, install.ErrFetch):
			fail(503, "installation_fetch")
		case errors.Is(err, ErrAssignment):
			fail(409, "assignment_busy")
		case errors.Is(err, ErrWorkspaceConflict):
			fail(403, "assignment_workspace")
		case errors.Is(err, ErrMCP):
			fail(409, "mcp_changed")
		case errors.Is(err, ErrTerminal):
			fail(403, "terminal_invalid")
		case errors.Is(err, ErrTerminalProgram):
			fail(400, "terminal_program")
		case errors.Is(err, ErrTerminalHost):
			fail(409, "terminal_host")
		case errors.Is(err, ErrTerminalGone):
			fail(409, "terminal_gone")
		case errors.Is(err, ErrItemGone):
			fail(409, "item_gone")
		case errors.Is(err, ErrFileScope):
			fail(403, "file_scope")
		case errors.Is(err, ErrFileEditor):
			fail(409, "file_editor")
		case errors.Is(err, ErrFileRevision):
			fail(409, "file_revision")
		case errors.Is(err, ErrFileFormat):
			fail(400, "file_format")
		case errors.Is(err, ErrFileLocked):
			fail(409, "file_locked")
		case errors.Is(err, ErrFileUncertain):
			fail(409, "file_uncertain")
		case errors.Is(err, ErrInvalidForm):
			fail(400, "invalid_form")
		case errors.Is(err, ErrContent):
			fail(400, "content")
		case errors.Is(err, ErrControls):
			fail(409, "settings")
		case errors.Is(err, ErrInstructions):
			fail(409, "instructions")
		case errors.Is(err, ErrReplay):
			fail(409, "replay_incomplete")
		case errors.Is(err, ErrCursor):
			fail(409, "cursor")
		case errors.Is(err, ErrSession):
			fail(404, "missing_session")
		case errors.Is(err, ErrAccount):
			fail(409, "account_changed")
		case errors.Is(err, ErrGap):
			fail(409, "snapshot_required")
		case errors.Is(err, ErrStale):
			fail(409, "stale")
		case errors.Is(err, errSessionInUse):
			fail(409, "session_in_use")
		case errors.Is(err, ErrConflict):
			fail(409, "conflict")
		case errors.Is(err, ErrCapacity):
			fail(429, "limit")
		case errors.Is(err, ErrUnsettled):
			fail(409, "review_required")
		case errors.Is(err, ErrStorage):
			fail(503, "storage")
		case errors.Is(err, ErrLaunch):
			fail(503, "launch")
		case errors.Is(err, ErrVersion):
			fail(400, "version")
		case errors.Is(err, ErrDenied):
			fail(403, "denied")
		default:
			fail(503, "unavailable")
		}
		return
	}
	out := encode(result)
	if out == nil {
		fail(503, "invalid_result")
		return
	}
	w.Write(out)
}

func (s *Local) operate(ctx context.Context, op string, q localRequest) (any, error) {
	if op == "manager_exchange" {
		if !q.Trust || q.Assistant == nil || !s.cfg.Full {
			return nil, ErrDenied
		}
		return s.assistant.exchange(ctx, *q.Assistant)
	}
	if op == "inspect" {
		return map[string]any{"contract": ContractVersion, "versions": []int{1, 2}, "profiles": []string{"fixture"}}, nil
	}
	switch op {
	case "account_inspect", "account_status", "account_login", "account_logout", "account_cancel", "account_url", "account_continue", "account_terminal_review", "account_terminal_start", "account_terminal_write":
		return s.accountOperation(ctx, op, q)
	case "install_locate", "install_state", "install_preview", "install_acquire", "install_stage", "install_verify", "install_activate", "install_disable", "install_cancel", "install_remove", "install_rollback":
		if q.Installation == nil {
			return nil, ErrDenied
		}
		if _, err := s.open(); err != nil {
			return nil, err
		}
		return s.installer.Do(ctx, op, *q.Installation, q.Trust)
	case "profile_options_review", "profile_options", "profile_history_review", "profile_history", "profile_preflight", "profile_secret", "profile_review", "profile_test", "profile_invalidate", "profile_chat_review", "profile_start":
		return s.profileAction(ctx, op, q)
	case "link_open", "link_pair", "link_exchange", "link_heartbeat", "link_background", "link_foreground", "link_share", "link_withdraw", "link_close", "link_status":
		return s.linkOperation(ctx, op, q)
	case "assignment_review", "assignment_start", "assignment_get", "assignment_wait", "assignment_list", "assignment_detail", "assignment_claim", "assignment_ack", "assignment_interrupt", "assignment_partial":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.assignmentOperation(ctx, op, q, localActor, "app")
	case "children", "child_cancel":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.branchOperation(q, localActor, op == "child_cancel")
	case "mcp_list", "mcp_review", "mcp_apply", "mcp_status", "mcp_revoke":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.mcpOperation(ctx, op, q, localActor)
	case "terminal_review", "terminal_start", "terminal_jobs", "terminal_output", "terminal_signal", "terminal_withdraw", "item_cancel":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.terminalOperation(ctx, op, q, localActor)
	case "file_preview", "file_apply", "file_withdraw", "file_checkpoints", "file_checkpoint_preview", "file_checkpoint_restore":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.fileOperation(op, q, localActor)
	case "decisions", "decision_answer":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		if op == "decisions" {
			return m.decisions(q.Viewer, localActor)
		}
		if !q.Trust {
			return nil, ErrDenied
		}
		return m.resolveDecision(q.Viewer, localActor, q.Ticket, q.Answer)
	case "compatibility", "display_enable", "display_disable":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.compatibilityOperation(q, op)
	case "session_controls", "session_config", "session_accept":
		if op != "session_controls" && !q.Trust {
			return nil, ErrDenied
		}
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.control(ctx, q.Viewer, localActor, op, q.Nonce, q.Control)
	case "session_recover":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		return m.recoverEvents(q.Viewer, localActor, q.After)
	case "session_initial", "session_capabilities", "session_list", "session_restore", "session_rename", "session_close", "session_delete":
		m, e := s.open()
		if e != nil {
			return nil, e
		}
		if op == "session_initial" {
			return m.sessionInitial(q.Viewer, localActor)
		}
		if !q.Trust && op != "session_list" && op != "session_capabilities" {
			return nil, ErrDenied
		}
		return m.manageSession(ctx, op, q.Viewer, localActor, q.Nonce, q.Session)
	case "review", "start", "attach", "heartbeat", "detach", "stop", "snapshot", "events", "prompt", "decide", "cancel", "receipt":
	default:
		return nil, ErrDenied
	}
	m, e := s.open()
	if e != nil {
		return nil, e
	}
	a := Authority{Actor: localActor, Profile: "fixture", Account: "no-login", Revision: 1, Workspace: s.directory,
		Context: context.Background(), Launch: true, Write: true, Decide: true}
	switch op {
	case "review":
		program, e := os.Executable()
		if e != nil {
			return nil, ErrLaunch
		}
		program, e = filepath.EvalSymlinks(program)
		if e != nil {
			return nil, ErrLaunch
		}
		preference := Stable
		switch q.Dialect {
		case 0, 1:
		case 2:
			preference = PreviewOnly
		default:
			return nil, ErrVersion
		}
		return m.Review(a, q.Chat, Launch{Program: program, Args: []string{"--acp-fixture"}, Profile: a.Profile, Account: a.Account, Workspace: a.Workspace, Revision: 1, Preference: preference})
	case "start":
		b, p, e := m.Start(ctx, a, q.Review, q.Trust)
		if e != nil {
			return nil, e
		}
		v, e := m.Attach(b, a.Actor)
		if e != nil {
			return nil, e
		}
		session, err := m.createSession(ctx, v, a)
		if err != nil {
			m.Stop(ctx, b, a.Actor)
			return nil, err
		}
		return map[string]any{"viewer": v, "version": p.Version, "session": session}, nil
	case "prompt":
		return struct{}{}, m.submitContent(q.Viewer, a.Actor, q.Nonce, q.Text, q.Blocks)
	case "decide":
		// Compatibility for the original fixed offline example only. A
		// profile decision always needs the complete proof and option ID.
		inbox, e := m.decisions(q.Viewer, a.Actor)
		if e != nil {
			return nil, e
		}
		if inbox.Profile != "fixture" {
			return nil, ErrDenied
		}
		return struct{}{}, m.decide(q.Viewer, a.Actor, q.Ticket, q.Choice)
	case "cancel":
		return struct{}{}, m.cancelTurn(q.Viewer, a.Actor, q.Nonce)
	case "receipt":
		state, err := m.receipt(q.Viewer, a.Actor, q.Nonce)
		return map[string]string{"state": state}, err
	case "attach":
		return m.transfer(q.Viewer, a.Actor)
	case "detach":
		return struct{}{}, m.Detach(q.Viewer, a.Actor)
	case "heartbeat":
		return struct{}{}, m.Heartbeat(q.Viewer, a.Actor)
	case "stop":
		m.mu.Lock()
		job, e := m.access(q.Viewer.Binding, a.Actor)
		if e == nil && job.writer != "" && job.writer != q.Viewer.Lease && job.views[job.writer].After(m.cfg.Now()) {
			e = ErrDenied
		}
		m.mu.Unlock()
		if e != nil {
			return nil, e
		}
		return struct{}{}, m.Stop(ctx, q.Viewer.Binding, a.Actor)
	case "snapshot":
		return m.Snapshot(q.Viewer, a.Actor)
	case "events":
		c, cancel := context.WithTimeout(ctx, 20*time.Second)
		defer cancel()
		page, e := m.Events(c, q.Viewer, a.Actor, q.After)
		if errors.Is(e, context.DeadlineExceeded) {
			return []Event{}, nil
		}
		return page, e
	}
	return nil, ErrDenied
}
