package acp

import (
	"context"
	"crypto/rand"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/devicelink"
)

// Operator owns one pre-provisioned executable. All workspace, identity
// and program choices come from the local headless service configuration.
type Operator struct {
	mu      sync.Mutex
	cfg     ManagerOptions
	manager *Manager
	runtime *devicelink.Runtime
	program string
	roots   []devicelink.WorkspaceRoot
	grant   Authority
	preview Review
	view    Viewer
	share   *sharedConversation
	closed  bool
}

func NewOperator(home, program string, roots []devicelink.WorkspaceRoot, runtime *devicelink.Runtime) *Operator {
	cfg := LocalOptions(filepath.Join(home, ".antigem_bridge", "acp-operator"), runtime.Status().Version)
	return &Operator{cfg: cfg, runtime: runtime, program: program, roots: roots}
}
func (o *Operator) Close() {
	o.mu.Lock()
	defer o.mu.Unlock()
	o.closed = true
	if o.share != nil {
		o.share.withdraw()
		o.share = nil
	}
	if o.manager != nil {
		_ = o.manager.Close()
		o.manager = nil
	}
}

func (o *Operator) owner() (*run, error) {
	if o.manager == nil || o.view.Chat == "" {
		return nil, ErrStale
	}
	r, e := o.manager.accountOwner(o.view, o.grant.Actor)
	if e == nil {
		return r, nil
	}
	// Operator leases expire like any other. Only the original binding
	// retained inside this process can reacquire one.
	reattached, e := o.manager.Attach(o.view.Binding, o.grant.Actor)
	if e != nil {
		return nil, e
	}
	o.view = reattached
	return o.manager.accountOwner(o.view, o.grant.Actor)
}

func (o *Operator) Command(line string, out io.Writer) error {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.closed || o.runtime.Context().Err() != nil {
		return ErrClosed
	}
	args := strings.Fields(line)
	if len(args) == 0 || args[0] == "help" {
		fmt.Fprintln(out, "acp review ROOT 1|2, acp start REVIEW, acp account, acp continue EPOCH, acp status, acp pending, acp answer TICKET OPTION, acp decline TICKET, acp share SLOT read|write|stop|decision=TICKET..., acp withdraw, acp stop")
		return nil
	}
	ctx, cancel := context.WithTimeout(o.runtime.Context(), 30*time.Second)
	defer cancel()
	switch args[0] {
	case "review":
		if len(args) != 3 || o.view.Chat != "" {
			return ErrDenied
		}
		index, e := strconv.Atoi(args[1])
		if e != nil || index <= 0 || index > len(o.roots) || !o.roots[index-1].Write || args[2] != "1" && args[2] != "2" {
			return ErrDenied
		}
		pref := Stable
		if args[2] == "2" {
			pref = PreviewOnly
		}
		if o.manager == nil {
			m, e := NewManager(o.cfg)
			if e != nil {
				return e
			}
			o.manager = m
		}
		workspace := o.roots[index-1].Path
		spec := Launch{Program: o.program, Workspace: workspace, Profile: "headless", Account: "operator", Revision: 1, Preference: pref, Env: map[string]string{}, Features: ClientFeatures{Children: true, Plans: true, Notices: true, BooleanOptions: true}}
		for _, name := range []string{"HOME", "PATH", "LANG", "TMPDIR"} {
			if v := os.Getenv(name); v != "" && authText(v, 8192) && !secretPattern.MatchString(v) {
				spec.Env[name] = v
			}
		}
		o.grant = Authority{Context: o.runtime.Context(), Actor: "local-operator", Purpose: "chat", Profile: spec.Profile, Account: spec.Account, Workspace: workspace, Revision: 1, Launch: true, Write: true, Decide: true}
		plan, e := o.manager.Review(o.grant, rand.Text(), spec)
		if e != nil {
			return e
		}
		o.preview = plan
		fmt.Fprintf(out, "Program %q. SHA-256 %s. Workspace %q. Version %d. Host account environment keys %q. Runs with operator permissions. Review ID %s.\n", plan.Program, plan.SHA256, workspace, pref, plan.EnvNames, plan.ID)
		return nil
	case "start":
		if len(args) != 2 || o.manager == nil || args[1] != o.preview.ID || o.view.Chat != "" {
			return ErrDenied
		}
		o.preview = Review{}
		b, _, e := o.manager.Start(ctx, o.grant, args[1], true)
		if e != nil {
			return e
		}
		view, e := o.manager.Attach(b, o.grant.Actor)
		if e != nil {
			_ = o.manager.Stop(ctx, b, o.grant.Actor)
			return e
		}
		o.view = view
		account, pending, e := o.manager.initialAccount(ctx, view, o.grant)
		if e != nil {
			return e
		}
		if pending {
			fmt.Fprintf(out, "Check account before continuing. State %q. Epoch %d.\n", account.State, account.Epoch)
			return nil
		}
		if _, e = o.manager.createSession(ctx, view, o.grant); e != nil {
			return e
		}
		fmt.Fprintln(out, "Ready. No peer access granted.")
		return nil
	case "stop":
		if len(args) != 1 || o.manager == nil || o.view.Chat == "" {
			return ErrDenied
		}
		if o.share != nil {
			o.share.withdraw()
			o.share = nil
		}
		e := o.manager.Stop(ctx, o.view.Binding, o.grant.Actor)
		o.view = Viewer{}
		return e
	case "withdraw":
		if len(args) != 1 || o.share == nil {
			return ErrDenied
		}
		o.share.withdraw()
		o.share = nil
		return nil
	}
	r, e := o.owner()
	if e != nil {
		return e
	}
	switch args[0] {
	case "account":
		view, e := o.manager.accountView(o.view, o.grant.Actor)
		if e != nil {
			return e
		}
		fmt.Fprintf(out, "State %q, epoch %d, blocked %t\n", view.State, view.Epoch, view.Blocked)
		for _, account := range view.Accounts {
			fmt.Fprintf(out, "Reported account %q, active %t\n", account.Label, account.Active)
		}
		return nil
	case "continue":
		if len(args) != 2 {
			return ErrDenied
		}
		epoch, e := strconv.ParseUint(args[1], 10, 64)
		if e != nil {
			return ErrDenied
		}
		_, e = o.manager.accountSession(ctx, o.view, o.grant, epoch)
		return e
	case "status":
		o.manager.mu.Lock()
		fmt.Fprintf(out, "Version %d, session %t, running %t, blocked %t, writer granted %t\n", r.dialect, r.session != "", r.turn != "", r.blocked, r.remoteWriter.Load())
		o.manager.mu.Unlock()
		return nil
	case "pending", "answer", "decline":
		box, e := o.manager.decisions(o.view, o.grant.Actor)
		if e != nil {
			return e
		}
		for _, d := range box.Pending {
			if args[0] == "pending" {
				fmt.Fprintf(out, "Ticket %s, session %q, request %q, subject %q, choices %q\n", d.Ticket, d.Session, d.Title, string(d.Subject), string(encode(d.Options)))
				continue
			}
			if len(args) < 2 || args[1] != d.Ticket {
				continue
			}
			reply := DecisionReply{Proof: d.Proof, Action: "cancel"}
			if args[0] == "answer" {
				if len(args) != 3 {
					return ErrDenied
				}
				reply.Action = "select"
				reply.Option = args[2]
			}
			_, e = o.manager.resolveDecision(o.view, o.grant.Actor, d.Ticket, reply)
			return e
		}
		if args[0] == "pending" {
			return nil
		}
	case "share":
		if len(args) < 3 || o.share != nil {
			return ErrDenied
		}
		slot, e := strconv.ParseUint(args[1], 10, 8)
		if e != nil {
			return ErrDenied
		}
		grant := LinkAction{Slot: byte(slot)}
		for _, name := range args[2:] {
			switch name {
			case "read":
				grant.Read = true
			case "write":
				grant.Write = true
			case "stop":
				grant.Stop = true
			default:
				if !strings.HasPrefix(name, "decision=") {
					return ErrDenied
				}
				grant.Ticket = strings.TrimPrefix(name, "decision=")
			}
		}
		share, e := o.manager.publishConversation(o.runtime, o.view, o.grant.Actor, grant)
		if e != nil {
			return e
		}
		o.share = share
		fmt.Fprintf(out, "Slot %d is available for per-peer review. Use services and allow-service.\n", slot)
		return nil
	}
	return ErrDenied
}
