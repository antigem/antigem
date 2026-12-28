package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"path/filepath"
	"slices"
	"sort"
	"strings"
	"time"
)

type DecisionOption struct {
	ID   string `json:"optionId"`
	Name string `json:"name"`
	Kind string `json:"kind"`
}

type Decision struct {
	Path                    string  `json:"path,omitempty"`
	Start                   *uint32 `json:"start,omitzero"`
	Limit                   *uint32 `json:"limit,omitzero"`
	command                 *terminalCreate
	file                    *textRequest
	Ticket                  string           `json:"ticket"`
	Proof                   string           `json:"proof"`
	Kind                    string           `json:"kind"`
	Title                   string           `json:"title"`
	Description             string           `json:"description,omitempty"`
	Session                 string           `json:"session,omitempty"`
	Tool                    string           `json:"tool,omitempty"`
	Terminal                string           `json:"terminal,omitempty"`
	Subject                 jsontext.Value   `json:"subject,omitzero"`
	Options                 []DecisionOption `json:"options,omitempty"`
	Form                    *Form            `json:"form,omitzero"`
	URL                     string           `json:"url,omitempty"`
	Host                    string           `json:"host,omitempty"`
	Created                 int64            `json:"created"`
	Expires                 int64            `json:"expires"`
	OwnerMethod             string           `json:"request,omitempty"`
	parent, external, claim string
}

type DecisionReply struct {
	Proof      string         `json:"proof"`
	Action     string         `json:"action"`
	Option     string         `json:"option,omitempty"`
	Persistent bool           `json:"persistent,omitempty"`
	Values     jsontext.Value `json:"values,omitzero"`
}

type Inbox struct {
	Terminal   bool       `json:"terminal,omitempty"`
	FilesRead  bool       `json:"filesRead,omitempty"`
	FilesWrite bool       `json:"filesWrite,omitempty"`
	Profile    string     `json:"profile"`
	Account    string     `json:"account"`
	Host       string     `json:"host"`
	Workspace  string     `json:"workspace"`
	Chat       string     `json:"chat"`
	Generation string     `json:"generation"`
	Root       string     `json:"root"`
	Persistent bool       `json:"persistent"`
	Pending    []Decision `json:"pending"`
}

func (c *Conn) knownSession(id string) bool {
	if id == "" {
		return false
	}
	return id == c.controls.session || c.activity != nil && c.activity.nodes[id] != nil || c.children[id] != ""
}

func (c *Conn) offer(f frame, ticket string) (*Decision, error) {
	if len(f.Params) > 256<<10 {
		return nil, ErrCapacity
	}
	now := time.Now()
	d := &Decision{Ticket: ticket, Proof: hashKey(c.generation, ticket, string(f.ID), string(f.Params)),
		Created: now.UnixMilli(), Expires: now.Add(c.limits.Decision).UnixMilli()}
	switch f.Method {
	case "terminal/create":
		return d, c.terminalOffer(f, d)
	case "fs/read_text_file", "fs/write_text_file":
		return d, c.fileOffer(f, d)
	case "session/request_permission":
		var params struct {
			Session     string           `json:"sessionId"`
			Title       string           `json:"title"`
			Description string           `json:"description"`
			Subject     jsontext.Value   `json:"subject"`
			Tool        jsontext.Value   `json:"toolCall"`
			Options     []DecisionOption `json:"options"`
		}
		if json.Unmarshal(f.Params, &params) != nil || !c.knownSession(params.Session) || len(params.Options) < 1 || len(params.Options) > 32 ||
			!authText(params.Description, 8192) {
			return nil, ErrProtocol
		}
		d.Kind = "permission"
		d.Session = params.Session
		d.Title = params.Title
		d.Description = params.Description
		d.Options = params.Options
		seen := map[string]bool{}
		for _, opt := range d.Options {
			if seen[opt.ID] || !validID(opt.ID) || !validID(opt.Kind) || opt.Name == "" || !authText(opt.Name, 512) {
				return nil, ErrProtocol
			}
			seen[opt.ID] = true
		}
		var sub struct {
			Type       string         `json:"type"`
			Command    string         `json:"command"`
			Cwd        string         `json:"cwd"`
			ToolID     string         `json:"toolCallId"`
			TerminalID string         `json:"terminalId"`
			Tool       jsontext.Value `json:"toolCall"`
		}
		if c.peer.Version == 1 {
			sub.Type = "tool_call"
			sub.Tool = params.Tool
			d.Subject = encode(map[string]any{"type": "tool_call", "toolCall": params.Tool})
		} else if params.Subject != nil && params.Subject.Kind() != 'n' {
			if params.Subject.Kind() != '{' || json.Unmarshal(params.Subject, &sub) != nil || !validID(sub.Type) {
				return nil, ErrProtocol
			}
			d.Subject = params.Subject.Clone()
		}
		switch sub.Type {
		case "command":
			if sub.Command == "" || len(sub.Command) > 65536 || strings.ContainsRune(sub.Command, 0) ||
				!filepath.IsAbs(sub.Cwd) || sub.Cwd != filepath.Clean(sub.Cwd) || !authText(sub.Cwd, 4096) {
				return nil, ErrProtocol
			}
			d.Tool = sub.ToolID
			d.Terminal = sub.TerminalID
		case "tool_call":
			var tool struct {
				ID    string `json:"toolCallId"`
				Title string `json:"title"`
			}
			if json.Unmarshal(sub.Tool, &tool) != nil || !validID(tool.ID) {
				return nil, ErrProtocol
			}
			d.Tool = tool.ID
			var data map[string]jsontext.Value
			if json.Unmarshal(sub.Tool, &data) != nil {
				return nil, ErrProtocol
			}
			data["sessionUpdate"] = encode("tool_call_update")
			msg := encode(map[string]any{"sessionId": d.Session, "update": data})
			if e := c.withdrawChanged(msg); e != nil {
				return nil, e
			}
			details := c.toolDetails[[2]string{d.Session, d.Tool}]
			if details == nil {
				details = sub.Tool
			}
			d.Subject = encode(map[string]any{"type": "tool_call", "toolCall": details})
			if c.peer.Version == 1 {
				if json.Unmarshal(details, &tool) != nil {
					return nil, ErrProtocol
				}
				d.Title = tool.Title
				if d.Title == "" {
					d.Title = d.Tool
					d.Subject = encode(map[string]any{"type": "unverified", "toolCall": details})
				}
			} else {
				c.emit(Event{Kind: "notification", Method: "session/update", Params: msg})
			}
			d.Proof = hashKey(d.Proof, string(d.Subject))
		}
		if d.Title == "" || !authText(d.Title, 4096) || !authText(d.Tool, 1024) || !authText(d.Terminal, 1024) {
			return nil, ErrProtocol
		}
	case "elicitation/create":
		var params struct {
			Session jsontext.Value `json:"sessionId"`
			Request jsontext.Value `json:"requestId"`
			Tool    jsontext.Value `json:"toolCallId"`
			Mode    string         `json:"mode"`
			Message string         `json:"message"`
			Schema  jsontext.Value `json:"requestedSchema"`
			URL     string         `json:"url"`
			ID      string         `json:"elicitationId"`
		}
		if json.Unmarshal(f.Params, &params) != nil || !authText(params.Message, 4096) || params.Message == "" ||
			(params.Session == nil) == (params.Request == nil) {
			return nil, ErrProtocol
		}
		if params.Session != nil {
			if json.Unmarshal(params.Session, &d.Session) != nil || !c.knownSession(d.Session) {
				return nil, ErrProtocol
			}
			if params.Tool != nil && (json.Unmarshal(params.Tool, &d.Tool) != nil || !validID(d.Tool)) {
				return nil, ErrProtocol
			}
		} else {
			key, ok := keyOf(params.Request, c.peer.Version)
			request := c.wait[key]
			if !ok || request == nil || !request.started || params.Tool != nil {
				return nil, ErrProtocol
			}
			if request.method == "auth/login" || request.method == "authenticate" {
				if params.Mode == "url" {
					return nil, nil
				}
			}
			d.parent = key
			d.OwnerMethod = request.method
		}
		d.Kind = params.Mode
		d.Title = params.Message
		switch params.Mode {
		case "form":
			if params.URL != "" || params.ID != "" || privateField.MatchString(params.Message) {
				return nil, ErrInvalidForm
			}
			form, e := parseForm(params.Schema, c.peer.Version)
			if e != nil {
				return nil, e
			}
			d.Form = &form
		case "url":
			if params.Schema != nil || !validID(params.ID) || len(c.auth.urls) >= 64 {
				return nil, ErrProtocol
			}
			h, err := secureBrowserTarget(params.URL)
			if err != nil {
				return nil, err
			}
			if c.auth.urls == nil {
				c.auth.urls = map[string]string{}
			}
			if _, exists := c.auth.urls[params.ID]; exists {
				return nil, ErrProtocol
			}
			d.URL = params.URL
			d.Host = h
			d.external = params.ID
			c.auth.urls[params.ID] = ticket
		default:
			return nil, ErrProtocol
		}
	default:
		return nil, nil
	}
	return d, nil
}

// Called before publishing tool changes. A changed subject cannot reuse an
// earlier approval even if the peer reuses its tool-call ID.
func (c *Conn) withdrawChanged(raw jsontext.Value) error {
	var event struct {
		Session string                    `json:"sessionId"`
		Update  map[string]jsontext.Value `json:"update"`
	}
	if json.Unmarshal(raw, &event) != nil {
		return ErrProtocol
	}
	var tool, term, kind string
	_ = json.Unmarshal(event.Update["toolCallId"], &tool)
	_ = json.Unmarshal(event.Update["terminalId"], &term)
	_ = json.Unmarshal(event.Update["sessionUpdate"], &kind)
	if kind != "tool_call" && kind != "tool_call_update" && kind != "terminal_update" {
		return nil
	}
	if tool != "" && kind != "terminal_update" {
		if c.toolDetails == nil {
			c.toolDetails = map[[2]string]jsontext.Value{}
		}
		key := [2]string{event.Session, tool}
		fields := map[string]jsontext.Value{}
		if prior := c.toolDetails[key]; prior != nil && kind != "tool_call" {
			_ = json.Unmarshal(prior, &fields)
		}
		for _, name := range []string{"toolCallId", "name", "kind", "title", "locations", "rawInput", "content", "status"} {
			if value, ok := event.Update[name]; ok {
				if value.Kind() == 'n' {
					delete(fields, name)
				} else {
					fields[name] = value
				}
			}
		}
		if len(c.toolDetails) >= 32 && c.toolDetails[key] == nil {
			clear(c.toolDetails)
		}
		if b := encode(fields); len(b) <= 65536 {
			c.toolDetails[key] = b
		} else {
			delete(c.toolDetails, key)
		}
	}
	relevant := false
	for _, field := range []string{"command", "cwd", "rawInput", "locations", "title", "kind", "name", "content"} {
		if _, seen := event.Update[field]; seen {
			relevant = true
		}
	}
	if !relevant {
		return nil
	}
	for key, cb := range c.incoming {
		d := cb.decision
		if d == nil || d.Session != event.Session {
			continue
		}
		if tool != "" && d.Tool == tool || term != "" && term == d.Terminal {
			if e := c.cancelCallback(key); e != nil {
				return e
			}
		}
	}
	return nil
}

func (r *run) mayPersist() bool {
	return r.profile.spec.Settings != nil && r.profile.spec.Settings.Policies["persistentGrants"]
}
func (m *Manager) decisions(v Viewer, actor string) (Inbox, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return Inbox{}, e
	}
	if !r.grant.Decide || !r.workspaceCurrent() {
		return Inbox{}, ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return Inbox{}, ErrAccount
	}
	out := Inbox{Terminal: r.dialect == 1 && c.features.Terminal || c.hasMCPTool("run_command") || len(c.terminals.jobs) > 0 || len(c.terminals.recent) > 0, FilesRead: r.dialect == 1 && c.features.FilesRead || c.hasMCPTool("read_text_file"), FilesWrite: r.dialect == 1 && c.features.FilesWrite || c.hasMCPTool("write_text_file"),
		Profile: r.grant.Profile, Account: r.grant.Account, Host: m.journal.host, Workspace: r.grant.Workspace,
		Chat: v.Chat, Root: r.session, Generation: v.Generation, Persistent: r.mayPersist()}
	for _, cb := range c.incoming {
		if d := cb.decision; d != nil && d.Expires > time.Now().UnixMilli() {
			item := *d
			if d.claim != "" {
				item.URL = ""
			}
			out.Pending = append(out.Pending, item)
		}
	}
	sort.SliceStable(out.Pending, func(i, j int) bool {
		if out.Pending[i].Created != out.Pending[j].Created {
			return out.Pending[i].Created < out.Pending[j].Created
		}
		return out.Pending[i].Ticket < out.Pending[j].Ticket
	})
	return out, nil
}

func (m *Manager) resolveDecision(v Viewer, actor, ticket string, reply DecisionReply) (any, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return nil, e
	}
	if !r.grant.Decide || !r.workspaceCurrent() || r.closedSession || r.blocked {
		return nil, ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return nil, ErrAccount
	}
	for key, cb := range c.incoming {
		d := cb.decision
		if d == nil || ticket == "" || d.Ticket != ticket {
			continue
		}
		if d.Proof != reply.Proof || time.Now().UnixMilli() >= d.Expires ||
			d.parent != "" && c.wait[d.parent] == nil || d.Session != "" && !c.knownSession(d.Session) {
			return nil, ErrStale
		}
		if d.claim != "" && (d.claim != v.Lease || d.file != nil || d.command != nil) {
			return nil, ErrStale
		}
		if reply.Action == "decline" && (d.file != nil || d.command != nil) {
			return struct{}{}, c.answer(key, cb, rpcError(cb.id, -32603), "answered")
		}
		if reply.Action == "cancel" {
			return struct{}{}, c.cancelCallback(key)
		}
		var result jsontext.Value
		switch d.Kind {
		case "permission":
			if reply.Action != "select" || reply.Option == "" || reply.Values != nil {
				return nil, ErrDenied
			}
			idx := slices.IndexFunc(d.Options, func(item DecisionOption) bool { return item.ID == reply.Option })
			if idx < 0 {
				return nil, ErrDenied
			}
			switch d.Options[idx].Kind {
			case "allow_once", "reject_once":
			case "allow_always", "reject_always":
				if !reply.Persistent || !r.mayPersist() {
					return nil, ErrDenied
				}
			default:
				return nil, ErrDenied
			}
			result = encode(map[string]any{"outcome": map[string]string{"outcome": "selected", "optionId": reply.Option}})
		case "form":
			switch reply.Action {
			case "decline":
				result = encode(map[string]string{"action": "decline"})
			case "accept":
				if d.Form == nil || d.Form.validate(reply.Values) != nil {
					return nil, ErrInvalidForm
				}
				result = encode(map[string]any{"action": "accept", "content": reply.Values})
			default:
				return nil, ErrDenied
			}
		case "url":
			switch reply.Action {
			case "open":
				if d.claim != "" {
					return nil, ErrStale
				}
				d.claim = v.Lease
				return map[string]string{"url": d.URL}, nil
			case "accept":
				if d.claim != v.Lease {
					return nil, ErrDenied
				}
				c.auth.urls[d.external] = ""
			case "decline":
				delete(c.auth.urls, d.external)
			default:
				return nil, ErrDenied
			}
			result = encode(map[string]string{"action": reply.Action})
		default:
			return nil, ErrDenied
		}
		if c.decisionWinners == nil {
			c.decisionWinners = map[string]string{}
		}
		if len(c.decisionWinners) >= 128 {
			clear(c.decisionWinners)
		}
		if e := c.answer(key, cb, frame{ID: cb.id, Result: result}, "answered"); e != nil {
			return nil, e
		}
		c.decisionWinners[d.Ticket] = hashKey(actor, v.Lease)
		return struct{}{}, nil
	}
	return nil, ErrStale
}

// The original offline example uses yes/no. Never map a generic boolean to
// an arbitrary peer choice when two offered options have the same kind.
func (m *Manager) decide(v Viewer, actor, ticket, choice string) error {
	items, e := m.decisions(v, actor)
	if e != nil {
		return e
	}
	if choice != "cancel" && choice != "allow_once" && choice != "reject_once" {
		return ErrDenied
	}
	for _, d := range items.Pending {
		if d.Ticket != ticket || d.Kind != "permission" {
			continue
		}
		action := DecisionReply{Proof: d.Proof, Action: "cancel"}
		if choice != "cancel" {
			if d.Session != items.Root {
				return ErrDenied
			}
			action.Action = "select"
			for _, o := range d.Options {
				if o.Kind == choice {
					if action.Option != "" {
						return ErrDenied
					}
					action.Option = o.ID
				}
			}
			if action.Option == "" {
				return ErrDenied
			}
		}
		_, e = m.resolveDecision(v, actor, ticket, action)
		return e
	}
	return ErrStale
}
