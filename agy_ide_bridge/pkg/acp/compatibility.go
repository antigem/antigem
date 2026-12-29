package acp

import (
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"gemini-server/pkg/acp/internal/contract"
)

// Inspection never forwards an extension, grants a callback or retains raw
// arguments. A descriptor can suggest one of two local scalar displays only.
type displayRule struct {
	Method  string `json:"method"`
	Field   string `json:"field"`
	Version int    `json:"version"`
}
type displayState struct {
	displayRule
	Enabled bool   `json:"enabled"`
	Expires int64  `json:"expires"`
	Last    string `json:"last,omitempty"`
}
type compatibilityView struct {
	Degraded       []string       `json:"degraded"`
	Dialect        int            `json:"dialect"`
	Capabilities   []string       `json:"capabilities"`
	Flags          []string       `json:"flags"`
	UnknownFlags   int            `json:"unknownFlags"`
	Ignored        uint64         `json:"ignored"`
	Rejected       uint64         `json:"rejected"`
	Opaque         uint64         `json:"opaque"`
	UnknownUpdates uint64         `json:"unknownUpdates"`
	UnknownOptions int            `json:"unknownOptions"`
	Missing        int            `json:"missing"`
	Unsupported    uint64         `json:"unsupported"`
	Review         string         `json:"review,omitempty"`
	Mappings       []displayState `json:"mappings"`
}
type compatibilityBook struct {
	degraded                     []string
	rules                        []displayState
	opaque, updates, unsupported uint64
	lease                        string
	review                       string
	until                        time.Time
}

var displayName = regexp.MustCompile(`^_[a-z][a-z0-9-]{0,30}/[a-z][a-z0-9_-]{0,38}$`)

func (b *compatibilityBook) initialize(peer Peer) {
	*b = compatibilityBook{}
	if len(peer.Capabilities) > 64<<10 {
		return
	}
	var caps struct {
		Meta map[string]jsontext.Value `json:"_meta"`
	}
	if json.Unmarshal(peer.Capabilities, &caps) != nil {
		return
	}
	raw := caps.Meta["ai.antigem/display"]
	if raw.Kind() != '[' || len(raw) > 4096 {
		return
	}
	var rules []displayRule
	if json.Unmarshal(raw, &rules, json.RejectUnknownMembers(true)) != nil || len(rules) > 8 {
		return
	}
	seen := map[string]bool{}
	for _, r := range rules {
		_, v1 := contract.Lookup(1, r.Method)
		_, v2 := contract.Lookup(2, r.Method)
		if v1 || v2 || seen[r.Method] || !displayName.MatchString(r.Method) || secretPattern.MatchString(r.Method) ||
			r.Version != 1 || (r.Field != "percent" && r.Field != "active") {
			return
		}
		seen[r.Method] = true
	}
	for _, r := range rules {
		b.rules = append(b.rules, displayState{displayRule: r})
	}
}

func (b *compatibilityBook) expire(now time.Time) {
	for i := range b.rules {
		r := &b.rules[i]
		if r.Enabled && now.UnixMilli() >= r.Expires {
			*r = displayState{displayRule: r.displayRule}
		}
	}
}

// Called only for unknown notifications under the connection lock. The
// value is never rendered as markup, sent to chat or used for actual state.
func (c *Conn) displayNotification(f frame, now time.Time) {
	b := &c.compatibility
	if len(b.rules) == 0 || c.auth.blocked || c.stage != nil || c.controls.session == "" ||
		f.ID != nil || f.Params.Kind() != '{' || len(f.Params) > 1024 {
		return
	}
	b.expire(now)
	for i := range b.rules {
		r := &b.rules[i]
		if !r.Enabled || f.Method != r.Method {
			continue
		}
		var body map[string]jsontext.Value
		var session string
		if json.Unmarshal(f.Params, &body) != nil || len(body) != 2 || json.Unmarshal(body["sessionId"], &session) != nil || session != c.controls.session {
			return
		}
		value := body[r.Field]
		switch r.Field {
		case "percent":
			var n int
			if value.Kind() == '0' && json.Unmarshal(value, &n) == nil && n >= 0 && n <= 100 {
				r.Last = strconv.Itoa(n) + "%"
			}
		case "active":
			if string(value) == "true" || string(value) == "false" {
				r.Last = string(value)
			}
		}
		return
	}
}

func (c *Conn) refused(method string) {
	b := &c.compatibility
	b.unsupported++
	// Only outbound baseline method names, never peer error text.
	if _, known := contract.Lookup(c.peer.Version, method); known && !slices.Contains(b.degraded, method) && len(b.degraded) < 32 {
		b.degraded = append(b.degraded, method)
	}
}

func (c *Conn) compatibilityView(args []string, now time.Time) compatibilityView {
	b := &c.compatibility
	b.expire(now)
	out := compatibilityView{Degraded: slices.Clone(b.degraded), Dialect: c.peer.Version, Ignored: c.log.counts.Ignored, Rejected: c.log.counts.Rejected,
		UnknownUpdates: b.updates, Opaque: b.opaque, Unsupported: b.unsupported, Missing: len(c.controls.view.Missing),
		Mappings: slices.Clone(b.rules)}
	for _, o := range c.controls.view.Options {
		if o.Type != "boolean" && o.Type != "select" {
			out.UnknownOptions++
		}
	}
	// Only known names are displayed. Even an option name can contain a secret.
	for _, arg := range args {
		if arg == "--" {
			break
		}
		if !strings.HasPrefix(arg, "-") {
			continue
		}
		flag, _, _ := strings.Cut(arg, "=")
		switch flag {
		case "--acp", "--stdio", "--model", "--experimental", "--config", "--verbose", "--debug":
			if !slices.Contains(out.Flags, flag) {
				out.Flags = append(out.Flags, flag)
			}
		default:
			out.UnknownFlags++
		}
	}
	for _, op := range []string{"session/load", "session/list", "session/resume", "session/set_title", "session/delete", "session/close", "auth/status", "auth/logout"} {
		if _, known := contract.Lookup(c.peer.Version, op); known && !slices.Contains(b.degraded, op) && c.peer.permits(op) {
			out.Capabilities = append(out.Capabilities, op)
		}
	}
	return out
}

func (m *Manager) compatibilityOperation(q localRequest, op string) (compatibilityView, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(q.Viewer, localActor)
	if e != nil || r.writer != q.Viewer.Lease || !r.grant.Write || r.remoteWriter.Load() || !r.workspaceCurrent() || r.closedSession || r.session == "" {
		return compatibilityView{}, ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked || c.err != nil || c.controls.session != r.session {
		return compatibilityView{}, ErrStale
	}
	b := &c.compatibility
	now := m.cfg.Now()
	if b.lease != r.writer {
		b.review = ""
		for i, r := range b.rules {
			b.rules[i] = displayState{displayRule: r.displayRule}
		}
		b.lease = r.writer
	}
	if op != "compatibility" {
		if !q.Trust || q.Dialect != c.peer.Version {
			return compatibilityView{}, ErrDenied
		}
		found := false
		for i := range b.rules {
			row := &b.rules[i]
			if q.Display != row.displayRule {
				continue
			}
			found = true
			switch op {
			case "display_enable":
				if q.Review == "" || b.review != q.Review || !now.Before(b.until) {
					return compatibilityView{}, ErrStale
				}
				*row = displayState{displayRule: row.displayRule, Enabled: true, Expires: now.Add(30 * time.Minute).UnixMilli()}
			case "display_disable":
				*row = displayState{displayRule: row.displayRule}
			default:
				return compatibilityView{}, ErrDenied
			}
		}
		if !found {
			return compatibilityView{}, ErrDenied
		}
	}
	view := c.compatibilityView(r.profile.review.Args, now)
	if len(view.Mappings) > 0 {
		b.review = rand.Text()
		b.until = now.Add(90 * time.Second)
		view.Review = b.review
	}
	return view, nil
}
