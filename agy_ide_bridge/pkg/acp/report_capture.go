package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"unicode/utf8"
)

const maxReportText = 32768

var reportSecret = regexp.MustCompile(`(?i)(?:bearer\s+\S+|(?:api[_-]?key|access[_-]?key|password|passwd|token|secret|authorization|cookie|credential)\s*[:=]\s*\S+|(?:sk-|ghp_|xox[baprs]-)[a-z0-9_-]{8,})`)

type workCapture struct {
	revision                            uint64
	redactor                            *strings.Replacer
	root                                string
	started, ended, followup, truncated bool
	messages                            map[string]string
	order                               []string
	size                                int
	tools                               map[string]AssignmentEvidence
	usage                               string
	secrets                             []string
}

func newWorkCapture(r *run) *workCapture {
	out := &workCapture{root: r.session, messages: map[string]string{}, tools: map[string]AssignmentEvidence{}}
	for k, v := range r.profile.spec.Env {
		if v != "" && (sensitiveName.MatchString(k) || secretPattern.MatchString(v)) {
			out.secrets = append(out.secrets, v)
		}
	}
	if r.profile.spec.Settings != nil {
		for _, item := range r.profile.spec.Settings.Environment {
			if item.Mode == "secret" && r.profile.spec.Env[item.Key] != "" {
				out.secrets = append(out.secrets, r.profile.spec.Env[item.Key])
			}
		}
	}
	for _, g := range r.mcp.grants {
		out.secrets = append(out.secrets, g.key)
		for _, key := range g.spec.public.Private {
			if v := g.spec.def.Headers[key]; v != "" {
				out.secrets = append(out.secrets, v)
			}
			if v := g.spec.def.Env[key]; v != "" {
				out.secrets = append(out.secrets, v)
			}
		}
	}
	pairs := []string{}
	slices.SortFunc(out.secrets, func(a, b string) int { return len(b) - len(a) })
	for _, value := range out.secrets {
		pairs = append(pairs, value, "[redacted]")
	}
	if len(pairs) > 0 {
		out.redactor = strings.NewReplacer(pairs...)
	}
	out.secrets = nil
	return out
}
func capText(s string, maxBytes int) string {
	if len(s) <= maxBytes {
		return s
	}
	if maxBytes <= 0 {
		return ""
	}
	for maxBytes > 0 && !utf8.RuneStart(s[maxBytes]) {
		maxBytes--
	}
	return s[:maxBytes]
}
func (c *workCapture) public(s string, n int) string {
	if strings.Contains(s, "PRIVATE KEY-----") {
		return "[redacted]"
	}
	if c.redactor != nil {
		s = c.redactor.Replace(s)
	}
	s = reportSecret.ReplaceAllString(s, "[redacted]")
	s = strings.Map(func(ch rune) rune {
		if ch < 32 && ch != '\n' && ch != '\t' || ch >= 0x7f && ch < 0xa0 || ch >= 0x202a && ch <= 0x202e || ch >= 0x2066 && ch <= 0x2069 {
			return -1
		}
		return ch
	}, s)
	return capText(s, n)
}
func reportText(raw jsontext.Value) string {
	if raw.Kind() == '[' {
		var blocks []jsontext.Value
		if json.Unmarshal(raw, &blocks) != nil {
			return ""
		}
		var out strings.Builder
		for _, b := range blocks {
			out.WriteString(reportText(b))
			if out.Len() > maxReportText*2 {
				break
			}
		}
		return out.String()
	}
	var content struct {
		Type string `json:"type"`
		Text string `json:"text"`
	}
	if json.Unmarshal(raw, &content) != nil || content.Type != "text" {
		return ""
	}
	return content.Text
}
func (w *workCapture) observe(e Event) {
	if !w.started || e.Kind != "notification" || e.Method != "session/update" {
		return
	}
	var event struct {
		Session string `json:"sessionId"`
		Update  struct {
			Tag     string         `json:"sessionUpdate"`
			Message string         `json:"messageId"`
			Content jsontext.Value `json:"content"`
			Name    string         `json:"title"`
			Tool    string         `json:"toolCallId"`
			Status  string         `json:"status"`
			State   jsontext.Value `json:"state"`
			Used    *uint64        `json:"used"`
			Size    *uint64        `json:"size"`
		} `json:"update"`
	}
	if json.Unmarshal(e.Params, &event) != nil || event.Session != w.root {
		return
	}
	u := event.Update
	if u.Tag == "state_update" {
		var state string
		if json.Unmarshal(u.State, &state) == nil && w.ended && (state == "running" || state == "requires_action") {
			w.followup = true
		}
		return
	}
	switch u.Tag {
	case "agent_message", "agent_message_chunk":
		if w.ended {
			w.followup = true
			return
		}
		id := u.Message
		if len(id) > 1024 {
			w.truncated = true
			return
		}
		prior, exists := w.messages[id]
		if !exists {
			if len(w.order) >= 64 {
				w.truncated = true
				return
			}
			w.order = append(w.order, id)
		}
		if u.Content == nil {
			return
		}
		text := reportText(u.Content)
		if u.Tag == "agent_message_chunk" {
			text = prior + text
		}
		w.size -= len(prior)
		if available := maxReportText*2 - w.size; len(text) > available {
			w.truncated = true
			text = capText(text, available)
		}
		w.size += len(text)
		w.messages[id] = text
	case "tool_call", "tool_call_update":
		if w.followup || !validID(u.Tool) {
			return
		}
		ev, known := w.tools[u.Tool]
		if !known && len(w.tools) >= 48 {
			w.truncated = true
			return
		}
		ev.Source = "worker"
		ev.Kind = "tool"
		if u.Name != "" {
			ev.Label = w.public(u.Name, 240)
		}
		if u.Status != "" {
			ev.Status = w.public(u.Status, 64)
		}
		w.tools[u.Tool] = ev
	case "usage_update":
		if w.ended || u.Used == nil {
			return
		}
		w.usage = string(encode(map[string]any{"used": u.Used, "size": u.Size}))
	}
}

func testProgram(j *terminalJob) string {
	name := strings.TrimSuffix(strings.ToLower(filepath.Base(j.cmd.Args[0])), ".exe")
	switch name {
	case "pytest", "jest", "vitest", "ctest", "go-test":
		return name
	case "go", "cargo", "npm", "pnpm", "yarn", "gradle", "gradlew", "dotnet", "mvn":
		if len(j.cmd.Args) > 1 && j.cmd.Args[1] == "test" {
			return name + " test"
		}
	}
	return ""
}

func (w *workCapture) evidence(c *Conn, r *run) []AssignmentEvidence {
	out := []AssignmentEvidence{}
	for _, path := range sortedMap(r.changedFiles) {
		label, e := filepath.Rel(r.grant.Workspace, path)
		if e != nil || !filepath.IsLocal(label) {
			label = filepath.Base(path)
		}
		out = append(out, AssignmentEvidence{"host", "file", w.public(label, 512), "applied"})
	}
	jobs := slices.Clone(c.terminals.recent)
	for _, key := range sortedMap(c.terminals.jobs) {
		jobs = append(jobs, c.terminals.jobs[key])
	}
	for _, j := range jobs {
		row := j.row()
		kind, name, outcome := "command", filepath.Base(row.Command), row.State
		if test := testProgram(j); test != "" {
			kind, name = "test", test
		}
		if row.Exit != nil {
			outcome = string(encode(row.Exit))
		}
		out = append(out, AssignmentEvidence{"host", kind, w.public(name, 128), outcome})
	}
	for _, key := range sortedMap(w.tools) {
		out = append(out, w.tools[key])
	}
	if w.usage != "" {
		out = append(out, AssignmentEvidence{"worker", "usage", "context", w.usage})
	}
	return out
}

// Executed with manager and connection locks. The host never infers a
// delegate result from a child notification or an idle foreground alone.
func (w *workCapture) project(c *Conn, r *run, rec assignmentRecord, share, details bool) assignmentRecord {
	report := &rec.Report
	report.Followup = w.followup
	report.Truncated = w.truncated
	var visible []string
	for _, id := range w.order {
		text := w.public(w.messages[id], 2*maxReportText)
		if text != "" {
			visible = append(visible, text)
		}
	}
	if len(visible) > 0 {
		last := visible[len(visible)-1]
		report.Text = capText(last, maxReportText)
		if len(report.Text) != len(last) {
			report.Truncated = true
		}
	}
	if details {
		rec.Detail = visible
		report.HasDetail = len(visible) > 0
	}
	if share {
		ev := w.evidence(c, r)
		if len(ev) > 48 {
			report.Truncated = true
			ev = ev[:48]
		}
		report.Evidence = ev
	}
	report.Pending = 0
	for _, cb := range c.incoming {
		if cb.decision != nil {
			report.Pending++
		}
	}
	report.Background = 0
	for _, b := range c.branches {
		if b.Stale {
			continue
		}
		if b.State != "idle" {
			report.Background++
		}
		if b.State == "unknown" {
			report.Uncertain = true
		}
	}
	if c.activity != nil {
		for _, a := range c.activity.nodes {
			report.Background += len(a.Background)
			if a.State == "unknown" {
				report.Uncertain = true
			}
			if a.State == "running" || a.State == "requires_action" {
				report.Background++
			}
		}
	}
	if c.terminals.running() {
		report.Background++
	}
	for _, item := range c.items {
		if !item.Final {
			report.Background++
		}
	}
	if c.unannounced || r.blocked || c.err != nil || c.auth.blocked {
		report.Uncertain = true
	}
	return rec
}
