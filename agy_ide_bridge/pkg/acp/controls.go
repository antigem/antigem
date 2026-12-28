package acp

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"slices"
	"strings"
	"unicode"
)

var (
	ErrControls     = errors.New("session settings changed")
	ErrInstructions = errors.New("unsupported system instructions")
)

type Choice struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Description string `json:"description,omitempty"`
	Group       string `json:"group,omitempty"`
	GroupName   string `json:"groupName,omitempty"`
}
type Setting struct {
	ID          string         `json:"id"`
	Type        string         `json:"type"`
	Name        string         `json:"name"`
	Category    string         `json:"category,omitempty"`
	Description string         `json:"description,omitempty"`
	Value       jsontext.Value `json:"value,omitzero"`
	Choices     []Choice       `json:"choices,omitempty"`
	Legacy      bool           `json:"legacy,omitempty"`
}
type AgentCommand struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	Argument    bool   `json:"argument"`
	Hint        string `json:"hint,omitempty"`
}
type ControlView struct {
	Revision uint64          `json:"revision"`
	Options  []Setting       `json:"options"`
	Commands []AgentCommand  `json:"commands"`
	Ignored  []OptionDefault `json:"ignored"`
	Missing  []string        `json:"missing"`
	Held     bool            `json:"held"`
}
type controlBook struct {
	writeAt uint64
	view    ControlView
	session string
	wants   []OptionDefault
	model   string
}
type ControlRequest struct {
	Revision uint64         `json:"revision"`
	ID       string         `json:"id,omitempty"`
	Value    jsontext.Value `json:"value,omitzero"`
}

func decodeChoices(raw jsontext.Value, v int) ([]Choice, error) {
	var options []jsontext.Value
	if raw.Kind() != '[' || json.Unmarshal(raw, &options) != nil || len(options) > 4096 || len(options) == 0 {
		return nil, ErrProtocol
	}
	var result []Choice
	groups := map[string]bool{}
	values := map[string]bool{}
	grouped := false
	add := func(item jsontext.Value, group, label string) error {
		var data struct {
			ID          string `json:"value"`
			Name        string `json:"name"`
			Description string `json:"description"`
		}
		if json.Unmarshal(item, &data) != nil || !validID(data.ID) || data.Name == "" || !authText(data.Name, 1024) ||
			!authText(data.Description, 4096) || values[data.ID] || len(result) >= 4096 {
			return ErrProtocol
		}
		values[data.ID] = true
		result = append(result, Choice{data.ID, data.Name, data.Description, group, label})
		return nil
	}
	for i, opt := range options {
		var d struct {
			ID     string           `json:"groupId"`
			Group  string           `json:"group"`
			Name   string           `json:"name"`
			Values []jsontext.Value `json:"options"`
			Value  *string          `json:"value"`
		}
		if json.Unmarshal(opt, &d) != nil {
			return nil, ErrProtocol
		}
		if v == 1 {
			d.ID = d.Group
		}
		if i == 0 {
			grouped = d.ID != ""
		}
		if grouped != (d.ID != "") {
			return nil, ErrProtocol
		}
		if !grouped {
			if d.Values != nil || add(opt, "", "") != nil {
				return nil, ErrProtocol
			}
			continue
		}
		if !validID(d.ID) || d.Name == "" || !authText(d.Name, 1024) || len(d.Values) == 0 || groups[d.ID] || d.Value != nil {
			return nil, ErrProtocol
		}
		groups[d.ID] = true
		for _, value := range d.Values {
			if e := add(value, d.ID, d.Name); e != nil {
				return nil, e
			}
		}
	}
	return result, nil
}

func (s Setting) allows(value jsontext.Value) bool {
	switch s.Type {
	case "boolean":
		return string(value) == "true" || string(value) == "false"
	case "select":
		var id string
		return value.Kind() == '"' && json.Unmarshal(value, &id) == nil && slices.ContainsFunc(s.Choices, func(c Choice) bool { return c.ID == id })
	default:
		return false
	}
}

func decodeOptions(raw jsontext.Value, p Peer, boolean bool) ([]Setting, error) {
	if raw == nil || p.Version == 1 && raw.Kind() == 'n' {
		return nil, nil
	}
	var rows []jsontext.Value
	if raw.Kind() != '[' || json.Unmarshal(raw, &rows) != nil || len(rows) > 2048 || len(raw) > 2<<20 {
		return nil, ErrProtocol
	}
	seen := map[string]bool{}
	result := make([]Setting, 0, len(rows))
	for _, entry := range rows {
		var d struct {
			ID          string         `json:"id"`
			Config      string         `json:"configId"`
			Name        string         `json:"name"`
			Kind        string         `json:"type"`
			Category    string         `json:"category"`
			Description string         `json:"description"`
			Value       jsontext.Value `json:"currentValue"`
			Options     jsontext.Value `json:"options"`
		}
		if json.Unmarshal(entry, &d) != nil {
			return nil, ErrProtocol
		}
		if p.Version == 2 {
			d.ID = d.Config
		}
		if !validID(d.ID) || seen[d.ID] || d.Name == "" || !authText(d.Name, 1024) || !validID(d.Kind) ||
			!authText(d.Category, 256) || !authText(d.Description, 4096) {
			return nil, ErrProtocol
		}
		seen[d.ID] = true
		item := Setting{ID: d.ID, Name: d.Name, Type: d.Kind, Category: d.Category, Description: d.Description}
		if d.Kind == "select" {
			values, e := decodeChoices(d.Options, p.Version)
			if e != nil {
				return nil, e
			}
			item.Choices = values
		}
		if d.Kind == "select" || d.Kind == "boolean" {
			if d.Kind == "boolean" && (d.Options != nil || p.Version == 1 && !boolean) {
				return nil, ErrProtocol
			}
			if !item.allows(d.Value) {
				return nil, ErrProtocol
			}
			item.Value = d.Value.Clone()
		}
		result = append(result, item)
	}
	return result, nil
}

func decodeLegacy(raw jsontext.Value) ([]Setting, error) {
	if raw == nil || raw.Kind() == 'n' {
		return nil, nil
	}
	var d struct {
		Current string   `json:"currentModeId"`
		Modes   []Choice `json:"availableModes"`
	}
	if json.Unmarshal(raw, &d) != nil || len(d.Modes) == 0 || len(d.Modes) > 1024 {
		return nil, ErrProtocol
	}
	seen := map[string]bool{}
	for i, mode := range d.Modes {
		if !validID(mode.ID) || seen[mode.ID] || mode.Name == "" || !authText(mode.Name, 1024) || !authText(mode.Description, 4096) {
			return nil, ErrProtocol
		}
		seen[mode.ID] = true
		d.Modes[i].Group = ""
		d.Modes[i].GroupName = ""
	}
	if !seen[d.Current] {
		return nil, ErrProtocol
	}
	return []Setting{{ID: "mode", Name: "Mode", Type: "select", Category: "mode", Choices: d.Modes, Value: encode(d.Current), Legacy: true}}, nil
}

func decodeCommands(raw jsontext.Value, v int) ([]AgentCommand, error) {
	if raw == nil || v == 1 && raw.Kind() == 'n' {
		return nil, nil
	}
	var list []jsontext.Value
	if raw.Kind() != '[' || json.Unmarshal(raw, &list) != nil || len(list) > 2048 || len(raw) > 1<<20 {
		return nil, ErrProtocol
	}
	seen := map[string]bool{}
	var out []AgentCommand
	for _, entry := range list {
		var d struct {
			Type        string         `json:"type"`
			Name        string         `json:"name"`
			Description *string        `json:"description"`
			Input       jsontext.Value `json:"input"`
		}
		if json.Unmarshal(entry, &d) != nil {
			return nil, ErrProtocol
		}
		if v == 2 && d.Type != "command" {
			continue
		}
		if seen[d.Name] || d.Name == "" || !authText(d.Name, 256) || strings.HasPrefix(d.Name, "/") ||
			strings.IndexFunc(d.Name, unicode.IsSpace) >= 0 || d.Description == nil || !authText(*d.Description, 8192) {
			return nil, ErrProtocol
		}
		seen[d.Name] = true
		cmd := AgentCommand{Name: d.Name, Description: *d.Description}
		if d.Input != nil && d.Input.Kind() != 'n' {
			var input struct {
				Type string `json:"type"`
				Hint string `json:"hint"`
			}
			if d.Input.Kind() != '{' || json.Unmarshal(d.Input, &input) != nil || !authText(input.Hint, 1024) {
				return nil, ErrProtocol
			}
			cmd.Argument = true
			if v == 1 || input.Type == "text" {
				cmd.Hint = input.Hint
			}
		}
		out = append(out, cmd)
	}
	return out, nil
}

func optionFields(raw jsontext.Value, peer Peer, boolean bool) ([]Setting, error) {
	var data struct {
		Options jsontext.Value `json:"configOptions"`
		Modes   jsontext.Value `json:"modes"`
	}
	if raw.Kind() != '{' || json.Unmarshal(raw, &data) != nil {
		return nil, ErrProtocol
	}
	settings, e := decodeOptions(data.Options, peer, boolean)
	if e == nil && peer.Version == 1 && len(settings) == 0 {
		return decodeLegacy(data.Modes)
	}
	return settings, e
}

func (o OptionDefault) selected() jsontext.Value {
	if o.Value != nil {
		return encode(*o.Value)
	}
	return encode(o.Choice)
}

func (b *controlBook) preferences(opts []Setting) []OptionDefault {
	result := slices.Clone(b.wants)
	if b.model != "" {
		id := "model"
		for _, opt := range opts {
			if opt.Category == "model" {
				id = opt.ID
				break
			}
		}
		if !slices.ContainsFunc(result, func(p OptionDefault) bool { return p.ID == id }) {
			result = append(result, OptionDefault{ID: id, Choice: b.model, Required: true})
		}
	}
	return result
}

func (b *controlBook) replace(next []Setting, initial bool) {
	v := &b.view
	v.Revision++
	v.Ignored = nil
	v.Missing = nil
	v.Held = false
	current := map[string]Setting{}
	for _, item := range next {
		current[item.ID] = item
	}
	if !initial {
		for _, prior := range v.Options {
			item, found := current[prior.ID]
			if !found || prior.Value != nil && item.Type == "select" && !item.allows(prior.Value) {
				v.Missing = append(v.Missing, prior.ID)
			}
		}
	}
	v.Options = next
	for _, pref := range b.preferences(next) {
		opt, exists := current[pref.ID]
		matches := exists && opt.allows(pref.selected())
		if matches && pref.Value != nil {
			matches = string(opt.Value) == string(pref.selected())
		} else if matches {
			var value string
			matches = json.Unmarshal(opt.Value, &value) == nil && value == pref.Choice
		}
		if !matches {
			v.Ignored = append(v.Ignored, pref)
			v.Held = v.Held || pref.Required
		}
	}
}

func (c *Conn) setupControls(stage *replayStage) error {
	opts, e := optionFields(stage.setup.Result, c.peer, c.features.BooleanOptions)
	if e != nil {
		return e
	}
	var data struct {
		Commands jsontext.Value `json:"availableCommands"`
	}
	if json.Unmarshal(stage.setup.Result, &data) != nil {
		return ErrProtocol
	}
	if c.peer.Version == 1 {
		// V1 sends commands as notifications. Only carry current, non-replay
		// state for this session. V2 setup replaces every earlier snapshot.
		data.Commands = nil
		for _, item := range stage.setup.Updates {
			if item.Replay || item.Session != stage.root {
				continue
			}
			var update struct {
				Tag      string         `json:"sessionUpdate"`
				Commands jsontext.Value `json:"availableCommands"`
			}
			if json.Unmarshal(item.Update, &update) == nil && update.Tag == "available_commands_update" {
				data.Commands = update.Commands
			}
		}
	}
	cmds, e := decodeCommands(data.Commands, c.peer.Version)
	if e != nil {
		return e
	}
	c.controls.session = stage.root
	for _, item := range stage.setup.Updates {
		if e := c.patchBranch(item.Session, item.Update, item.Replay); e != nil {
			return e
		}
		if !item.Replay {
			c.trackItem(encode(map[string]any{"sessionId": item.Session, "update": item.Update}))
		}
	}
	c.controls.view.Commands = cmds
	c.controls.replace(opts, true)
	stage.setup.Controls = c.controls.view
	return nil
}

func (c *Conn) controlsUpdate(raw jsontext.Value) error {
	var data struct {
		ID     string `json:"sessionId"`
		Update struct {
			Tag      string         `json:"sessionUpdate"`
			Options  jsontext.Value `json:"configOptions"`
			Commands jsontext.Value `json:"availableCommands"`
			Mode     string         `json:"currentModeId"`
		} `json:"update"`
	}
	if json.Unmarshal(raw, &data) != nil {
		return ErrProtocol
	}
	if data.ID != c.controls.session {
		return nil
	}
	v := &c.controls.view
	switch data.Update.Tag {
	case "config_option_update":
		if data.Update.Options.Kind() != '[' {
			return ErrProtocol
		}
		options, e := decodeOptions(data.Update.Options, c.peer, c.features.BooleanOptions)
		if e != nil {
			return e
		}
		c.controls.replace(options, false)
	case "available_commands_update":
		if data.Update.Commands.Kind() != '[' {
			return ErrProtocol
		}
		cmds, e := decodeCommands(data.Update.Commands, c.peer.Version)
		if e != nil {
			return e
		}
		v.Commands = cmds
		v.Revision++
	case "current_mode_update":
		if c.peer.Version == 1 && len(v.Options) == 1 && v.Options[0].Legacy {
			return c.setLegacy(encode(data.Update.Mode))
		}
	}
	return nil
}

func (c *Conn) setLegacy(value jsontext.Value) error {
	current := slices.Clone(c.controls.view.Options)
	if len(current) != 1 || !current[0].Legacy || !current[0].allows(value) {
		return ErrProtocol
	}
	current[0].Value = value.Clone()
	c.controls.replace(current, false)
	return nil
}

func (c *Conn) confirmOption(raw jsontext.Value) error {
	var data struct {
		Options jsontext.Value `json:"configOptions"`
	}
	if json.Unmarshal(raw, &data) != nil || data.Options.Kind() != '[' {
		return ErrProtocol
	}
	options, e := decodeOptions(data.Options, c.peer, c.features.BooleanOptions)
	if e != nil {
		return e
	}
	c.controls.replace(options, false)
	return nil
}

func wireOption(v int, id string, value jsontext.Value) map[string]any {
	body := map[string]any{"configId": id, "value": value}
	if value.Kind() == 't' || value.Kind() == 'f' {
		body["type"] = "boolean"
	} else if v == 2 {
		body["type"] = "id"
	}
	return body
}

// Read-only inspection runs after initialization in the reviewed project. The
// result is provisional and never substituted for the setup response.
func querySettings(ctx context.Context, c *Conn, spec Launch, id string) ([]Setting, error) {
	params := map[string]any{"cwd": spec.Workspace}
	if id != "" {
		params["sessionId"] = id
	}
	if spec.Settings != nil && len(spec.Settings.Roots) > 0 {
		if !capabilityView(c.peer).Roots {
			return nil, ErrDenied
		}
		params["additionalDirectories"] = spec.Settings.Roots
	}
	if !c.peer.permits("session/options") {
		return nil, ErrControls
	}
	raw, e := c.Do(ctx, Command{ContractVersion, c.Generation(), "session/options", encode(params)})
	if e != nil {
		return nil, e
	}
	return optionFields(raw, c.peer, c.features.BooleanOptions)
}

func setupSettings(ctx context.Context, c *Conn, spec Launch, id string, params map[string]any) error {
	p := spec.Settings
	if p == nil {
		return nil
	}
	if p.Instructions != nil {
		key := "session.systemPrompt"
		if c.peer.Version == 1 {
			key = "sessionCapabilities.systemPrompt"
		}
		if !c.peer.Supports(key) || p.Instructions.Mode == "override" && !c.peer.Supports(key+".mode.override") {
			return ErrInstructions
		}
		blocks := []map[string]string{}
		for _, text := range p.Instructions.Blocks {
			blocks = append(blocks, map[string]string{"type": "text", "text": text})
		}
		params["systemPrompt"] = map[string]any{"mode": p.Instructions.Mode, "content": blocks}
	}
	if len(p.Options) == 0 && p.Model == "" {
		return nil
	}
	c.mu.Lock()
	c.controls.wants = slices.Clone(p.Options)
	c.controls.model = p.Model
	c.mu.Unlock()
	if !c.peer.permits("session/options") {
		return nil
	}
	options, e := querySettings(ctx, c, spec, id)
	if e != nil {
		return e
	}
	wanted := map[string]OptionDefault{}
	for _, v := range c.controls.preferences(options) {
		wanted[v.ID] = v
	}
	entries := []map[string]any{}
	for _, setting := range options {
		o, ok := wanted[setting.ID]
		if !ok || setting.Legacy || o.Value != nil && setting.Type != "boolean" || o.Value == nil && setting.Type != "select" {
			continue
		}
		entries = append(entries, wireOption(c.peer.Version, o.ID, o.selected()))
	}
	if len(entries) > 0 {
		params["configOptions"] = entries
	}
	return nil
}

func (m *Manager) control(ctx context.Context, v Viewer, actor, op, nonce string, q ControlRequest) (ControlView, error) {
	m.mu.Lock()
	r, e := m.viewer(v, actor)
	if e == nil && op != "session_controls" {
		r, e = m.controllable(v, actor)
	}
	if e != nil {
		m.mu.Unlock()
		return ControlView{}, e
	}
	c := r.process.conn
	c.mu.Lock()
	if r.session == "" || c.controls.session != r.session || c.auth.blocked || r.closedSession {
		c.mu.Unlock()
		m.mu.Unlock()
		return ControlView{}, ErrStale
	}
	view := c.controls.view
	if op == "session_controls" {
		c.mu.Unlock()
		m.mu.Unlock()
		return view, nil
	}
	if q.Revision != view.Revision || r.turn != "" {
		c.mu.Unlock()
		m.mu.Unlock()
		return ControlView{}, ErrControls
	}
	if op == "session_accept" {
		c.controls.view.Held = false
		c.controls.view.Revision++
		view = c.controls.view
		c.mu.Unlock()
		m.mu.Unlock()
		return view, nil
	}
	i := slices.IndexFunc(view.Options, func(o Setting) bool { return o.ID == q.ID })
	if op != "session_config" || i < 0 || !view.Options[i].allows(q.Value) {
		c.mu.Unlock()
		m.mu.Unlock()
		return ControlView{}, ErrControls
	}
	method := "session/set_config_option"
	params := wireOption(c.peer.Version, q.ID, q.Value)
	if view.Options[i].Legacy {
		if r.dialect != 1 {
			c.mu.Unlock()
			m.mu.Unlock()
			return ControlView{}, ErrDenied
		}
		method = "session/set_mode"
		params = map[string]any{"modeId": q.Value}
	}
	params["sessionId"] = r.session
	c.controls.writeAt = q.Revision
	r.management = true
	c.mu.Unlock()
	m.mu.Unlock()
	_, err := m.dispatch(ctx, v, actor, nonce, method, encode(params))
	m.mu.Lock()
	defer m.mu.Unlock()
	r.management = false
	c.mu.Lock()
	defer c.mu.Unlock()
	c.controls.writeAt = 0
	if c.auth.blocked || v.Lease != r.writer || r.ctx.Err() != nil {
		return ControlView{}, ErrStale
	}
	if err == nil && method == "session/set_mode" && c.controls.view.Revision == q.Revision {
		err = c.setLegacy(q.Value)
	}
	var uncertain *Unconfirmed
	if errors.As(err, &uncertain) {
		r.blocked = true
	}
	return c.controls.view, err
}
