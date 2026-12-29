package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"regexp"
	"slices"
	"sort"
	"strconv"
	"strings"
	"unicode/utf16"

	"gemini-server/pkg/acp/internal/rollout"
)

// The app retains the complete versioned document, including inert future
// fields. Only these typed fields have meaning on this host. No launch command
// is reconstructed from the display string.
type ProfileInput struct {
	ID       string            `json:"id"`
	Revision uint64            `json:"revision"`
	Project  string            `json:"project,omitempty"`
	Document jsontext.Value    `json:"document"`
	Once     jsontext.Value    `json:"once,omitzero"`
	Inputs   map[string]string `json:"inputs,omitempty"`
}

type OptionDefault struct {
	ID       string `json:"configId"`
	Choice   string `json:"choice,omitempty"`
	Value    *bool  `json:"value,omitzero"`
	Required bool   `json:"required,omitempty"`
}

type ProfileProtocol struct {
	RequiredExtensions []string `json:"requiredExtensions,omitempty"`
	Preferred          int      `json:"preferred"`
	Allowed            []int    `json:"allowed"`
}

type profileEnv struct {
	Inherit []string            `json:"inherit,omitempty"`
	Set     map[string]string   `json:"set,omitempty"`
	Paths   map[string][]string `json:"paths,omitempty"`
	Secrets map[string]string   `json:"secretRefs,omitempty"`
	Unset   []string            `json:"unset,omitempty"`
}

type ContextBlock struct {
	Name     string `json:"name"`
	Text     string `json:"text"`
	Revision string `json:"revision,omitempty"`
}

type SystemInstructions struct {
	Mode   string   `json:"mode"`
	Blocks []string `json:"blocks"`
}

type layer struct {
	RequiredExtensions []string            `json:"requiredExtensions,omitempty"`
	Transport          string              `json:"transport,omitempty"`
	Context            *[]ContextBlock     `json:"context,omitzero"`
	Instructions       *SystemInstructions `json:"systemPrompt,omitzero"`
	Program            *string             `json:"program,omitzero"`
	Cwd                *string             `json:"cwd,omitzero"`
	Runtime            *string             `json:"runtime,omitzero"`
	Literal            *bool               `json:"literal,omitzero"`
	Args               *[]string           `json:"args,omitzero"`
	Prepend            []string            `json:"prependArgs,omitempty"`
	Append             []string            `json:"appendArgs,omitempty"`
	Replace            map[string]string   `json:"replaceArgs,omitempty"`
	Variables          map[string]string   `json:"variables,omitempty"`
	Environment        profileEnv          `json:"environment,omitempty"`
	Roots              *[]string           `json:"roots,omitzero"`
	Protocol           *ProfileProtocol    `json:"protocol,omitzero"`
	Options            *[]OptionDefault    `json:"options,omitzero"`
	Policies           map[string]bool     `json:"policies,omitempty"`
	Timeouts           map[string]int      `json:"timeouts,omitempty"`
	Model              *string             `json:"model,omitzero"`
	ConfigFile         *string             `json:"configFile,omitzero"`
}

type profileDocument struct {
	Source jsontext.Value `json:"source,omitzero"`
	layer
	Managed  string           `json:"managed,omitempty"`
	Format   int              `json:"formatVersion"`
	Label    string           `json:"label"`
	Account  string           `json:"account,omitempty"`
	Registry layer            `json:"registry,omitempty"`
	Template layer            `json:"template,omitempty"`
	Presets  map[string]layer `json:"presets,omitempty"`
	Session  layer            `json:"session,omitempty"`
}

type profileHost struct {
	OS, CPU, Home, Data, Host string
	Environment               func(string) (string, bool)
	Secret                    func(profile, account, alias string) (value, revision string, ok bool)
}

type profileIssue struct {
	Code  string   `json:"code"`
	Field string   `json:"field"`
	Chain []string `json:"chain,omitempty"`
}

type environmentView struct {
	Key       string `json:"key"`
	Origin    string `json:"origin"`
	Mode      string `json:"mode"`
	Alias     string `json:"alias,omitempty"`
	Available bool   `json:"available"`
}

type ProfileReport struct {
	BridgeVersion string              `json:"bridgeVersion,omitempty"`
	Context       []ContextBlock      `json:"context,omitempty"`
	Instructions  *SystemInstructions `json:"systemPrompt,omitzero"`
	Managed       string              `json:"managed,omitempty"`
	Host          string              `json:"host"`
	Platform      string              `json:"platform"`
	Account       string              `json:"account"`
	Revision      uint64              `json:"revision"`
	Runtime       string              `json:"runtime"`
	Program       string              `json:"program"`
	Cwd           string              `json:"cwd"`
	Args          []string            `json:"args"`
	Environment   []environmentView   `json:"environment"`
	Roots         []string            `json:"roots"`
	Protocol      ProfileProtocol     `json:"protocol"`
	Options       []OptionDefault     `json:"options"`
	Model         string              `json:"model,omitempty"`
	ConfigFile    string              `json:"configFile,omitempty"`
	Policies      map[string]bool     `json:"policies"`
	Timeouts      map[string]int      `json:"timeouts"`
	Origins       map[string]string   `json:"origins"`
	Issues        []profileIssue      `json:"issues"`
	Illustration  string              `json:"illustration,omitempty"`
	Fingerprint   string              `json:"fingerprint,omitempty"`
}

type reference struct{ text, origin, mode string }
type resolver struct {
	source                            rollout.Release
	host                              profileHost
	input                             ProfileInput
	report                            ProfileReport
	vars, env                         map[string]reference
	keys                              map[string]string
	values                            map[string]string
	revisions                         map[string]string
	resolved                          map[string]string
	project, separator, pathSeparator string
	literal                           bool
	budget                            int
}

var (
	aliasPattern  = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9_./-]{0,127}$`)
	sensitiveName = regexp.MustCompile(`(?i)(access[_-]?key|api[_-]?key|secret|token|password|passwd|private[_-]?key|credential|authorization|bearer|auth[_-]?key|cookie)`)
	secretPattern = regexp.MustCompile(`(?i)(bearer\s+\S+|(?:https?|wss?)://[^/\s]*@|(?:sk-|ghp_|xox[baprs]-)[A-Za-z0-9_-]{10,}|-----BEGIN .*PRIVATE KEY|(?:api[_-]?key|token|password|secret|authorization)\s*[=:])`)
)

func (r *resolver) issue(field, code string, chain ...string) {
	if len(r.report.Issues) < 64 {
		r.report.Issues = append(r.report.Issues, profileIssue{code, field, slices.Clone(chain)})
	}
}
func (r *resolver) normalize(name string) string {
	if r.host.OS == "windows" {
		return strings.ToUpper(name)
	}
	return name
}
func (r *resolver) addEnvironment(e profileEnv, origin string) {
	seen := map[string]bool{}
	add := func(name, mode, text string) {
		k := r.normalize(name)
		if !safeName(name) {
			r.issue("environment", "invalid_name")
			return
		}
		if seen[k] {
			r.issue("environment."+k, "duplicate")
			return
		}
		seen[k] = true
		if mode == "secret" && !aliasPattern.MatchString(text) {
			r.issue("environment."+k, "invalid_alias")
			return
		}
		if mode != "unset" && mode != "secret" && (sensitiveName.MatchString(name) || secretPattern.MatchString(text)) {
			r.issue("environment."+k, "use_secret_reference")
			return
		}
		if mode == "inherit" && strings.HasPrefix(strings.ToUpper(name), "ANTIGEM_") {
			r.issue("environment."+k, "private_host_name")
			return
		}
		r.keys[k] = name
		r.env[k] = reference{text, origin, mode}
		r.report.Origins["environment."+k] = origin
	}
	for _, name := range e.Inherit {
		add(name, "inherit", "")
	}
	for _, name := range sortedMap(e.Set) {
		add(name, "set", e.Set[name])
	}
	for _, name := range sortedMap(e.Paths) {
		add(name, "paths", strings.Join(e.Paths[name], r.pathSeparator))
	}
	for _, name := range sortedMap(e.Secrets) {
		add(name, "secret", e.Secrets[name])
	}
	for _, name := range e.Unset {
		add(name, "unset", "")
	}
}

func sortedMap[V any](m map[string]V) []string {
	keys := make([]string, 0, len(m))
	for key := range m {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	return keys
}

func (r *resolver) apply(l layer, name string) {
	// No experimental or vendor method is mandatory in this build. Later
	// layers cannot silently clear a requirement declared by an earlier one.
	if len(l.RequiredExtensions) > 0 || l.Protocol != nil && len(l.Protocol.RequiredExtensions) > 0 {
		r.issue(name+".requiredExtensions", "extension_required")
	}
	if l.Transport != "" && l.Transport != "stdio" {
		r.issue(name+".transport", "transport_unsupported")
	}
	out := &r.report
	origin := func(key string) { out.Origins[key] = name }
	set := func(key string, source *string, dest *string) {
		if source != nil {
			*dest = *source
			origin(key)
		}
	}
	set("program", l.Program, &out.Program)
	set("cwd", l.Cwd, &out.Cwd)
	set("runtime", l.Runtime, &out.Runtime)
	set("model", l.Model, &out.Model)
	set("configFile", l.ConfigFile, &out.ConfigFile)
	if l.Context != nil {
		if name == "registry" {
			r.issue("context", "untrusted_source")
		} else {
			out.Context = slices.Clone(*l.Context)
			origin("context")
		}
	}
	if l.Instructions != nil {
		if name == "registry" || name == "project" {
			r.issue("systemPrompt", "untrusted_source")
		} else {
			copy := *l.Instructions
			copy.Blocks = slices.Clone(copy.Blocks)
			out.Instructions = &copy
			origin("systemPrompt")
		}
	}
	if l.Literal != nil {
		r.literal = *l.Literal
		origin("literal")
	}
	if l.Protocol != nil {
		out.Protocol = *l.Protocol
		out.Protocol.RequiredExtensions = nil
		origin("protocol")
	}
	if l.Roots != nil {
		out.Roots = slices.Clone(*l.Roots)
		origin("roots")
	}
	if l.Options != nil {
		out.Options = slices.Clone(*l.Options)
		origin("options")
	}
	if l.Args != nil {
		for i := range out.Args {
			delete(out.Origins, fmt.Sprintf("args.%d", i))
		}
		out.Args = slices.Clone(*l.Args)
		for i := range out.Args {
			origin(fmt.Sprintf("args.%d", i))
		}
	}
	if n := len(l.Prepend); n > 0 {
		for i := len(out.Args) - 1; i >= 0; i-- {
			out.Origins[fmt.Sprintf("args.%d", i+n)] = out.Origins[fmt.Sprintf("args.%d", i)]
		}
		out.Args = append(slices.Clone(l.Prepend), out.Args...)
		for i := range l.Prepend {
			origin(fmt.Sprintf("args.%d", i))
		}
	}
	for _, arg := range l.Append {
		origin(fmt.Sprintf("args.%d", len(out.Args)))
		out.Args = append(out.Args, arg)
	}
	for _, key := range sortedMap(l.Replace) {
		i, err := strconv.Atoi(key)
		if err != nil || strconv.Itoa(i) != key || i < 0 || i >= len(out.Args) {
			r.issue("args", "invalid_index")
			continue
		}
		out.Args[i] = l.Replace[key]
		origin("args." + key)
	}
	for _, k := range sortedMap(l.Variables) {
		v := l.Variables[k]
		if !safeName(k) {
			r.issue("variables", "invalid_name")
			continue
		}
		if sensitiveName.MatchString(k) || secretPattern.MatchString(v) {
			r.issue("variables."+k, "use_secret_reference")
			continue
		}
		r.vars[k] = reference{v, name, "var"}
		origin("variables." + k)
	}
	r.addEnvironment(l.Environment, name)
	for _, k := range sortedMap(l.Policies) {
		if !safeName(k) {
			r.issue("policies", "invalid_name")
			continue
		}
		// Registry metadata cannot grant any client capability. A higher
		// layer can narrow a limit but cannot loosen a previous denial.
		if v, exists := out.Policies[k]; !exists || v {
			if name == "registry" && l.Policies[k] {
				continue
			}
			if l.Policies[k] && name != "profile" {
				continue
			}
			out.Policies[k] = l.Policies[k]
			origin("policies." + k)
		}
	}
	for _, k := range sortedMap(l.Timeouts) {
		v := l.Timeouts[k]
		maximum, ok := timeoutBounds[k]
		if !ok || v < 1 || v > maximum {
			r.issue("timeouts", "outside_host_limit")
			continue
		}
		if old, ok := out.Timeouts[k]; ok && name != "profile" && v > old {
			continue
		}
		out.Timeouts[k] = v
		origin("timeouts." + k)
	}
}

var timeoutBounds = map[string]int{
	"startup": 120, "initialize": 120, "login": 1800, "callback": 1800, "firstOutput": 600,
	"inactivity": 7200, "total": 86400, "reconnect": 300, "cancel": 60, "idle": 86400,
}

func (r *resolver) lookup(token, field string, chain []string) (string, bool) {
	switch token {
	case "workspace.path":
		return r.project, r.project != ""
	case "workspace.name":
		s := strings.TrimRight(r.project, "/\\")
		return s[strings.LastIndexAny(s, "/\\")+1:], s != ""
	case "runtime.home":
		return r.host.Home, r.host.Home != ""
	case "agent.data":
		return r.host.Data, r.host.Data != ""
	case "host.os":
		return r.host.OS, true
	case "host.cpu":
		return r.host.CPU, true
	case "path.separator":
		return r.pathSeparator, true
	case "file.separator":
		return r.separator, true
	case "account.alias":
		return r.report.Account, true
	}
	kind, key, found := strings.Cut(token, ".")
	if !found || !safeName(key) {
		r.issue(field, "bad_reference")
		return "", false
	}
	if kind == "env" {
		key = r.normalize(key)
		token = kind + "." + key
	}
	if v, ok := r.resolved[token]; ok {
		return v, true
	}
	if len(chain) >= 24 || slices.Contains(chain, token) {
		r.issue(field, "cycle", append(chain, token)...)
		return "", false
	}
	chain = append(chain, token)
	var ref reference
	var ok bool
	switch kind {
	case "var":
		ref, ok = r.vars[key]
	case "input":
		v, ok := r.input.Inputs[key]
		if sensitiveName.MatchString(key) || secretPattern.MatchString(v) {
			r.issue(field, "use_secret_reference", chain...)
			return "", false
		}
		return v, ok
	case "env":
		ref, ok = r.env[key]
		if ref.mode == "secret" || sensitiveName.MatchString(key) {
			r.issue(field, "secret_interpolation", chain...)
			return "", false
		}
		if ref.mode == "inherit" {
			// Only non-sensitive, explicitly selected system facts may
			// leave an environment sink and become part of a public vector.
			switch strings.ToUpper(key) {
			case "PATH", "HOME", "USERPROFILE", "TEMP", "TMPDIR", "TMP", "LANG", "SHELL", "SYSTEMROOT", "LOCALAPPDATA", "APPDATA", "PREFIX":
			default:
				r.issue(field, "private_inheritance", chain...)
				return "", false
			}
			if r.host.Environment == nil {
				return "", false
			}
			v, exists := r.host.Environment(r.keys[key])
			if secretPattern.MatchString(v) {
				r.issue(field, "private_inheritance", chain...)
				return "", false
			}
			return v, exists
		}
	default:
		r.issue(field, "bad_reference", chain...)
		return "", false
	}
	if !ok || ref.mode == "unset" {
		return "", false
	}
	n := len(r.report.Issues)
	v := r.expand(ref.text, field, chain)
	if len(r.report.Issues) != n {
		return "", false
	}
	r.resolved[token] = v
	return v, true
}

// Parse the original template exactly once. Expanded strings, including host
// input, are literal data. A missing value cannot drop a positional argument.
func (r *resolver) expand(text, field string, chain []string) string {
	if strings.ContainsRune(text, 0) || len(text) > 65536 {
		r.issue(field, "invalid_text")
		return ""
	}
	if r.literal {
		return text
	}
	var b strings.Builder
	for len(text) > 0 {
		r.budget--
		if r.budget < 0 || b.Len() > 65536 || len(r.report.Issues) >= 64 {
			r.issue(field, "expansion_limit")
			return ""
		}
		i := strings.IndexByte(text, '$')
		if i < 0 {
			b.WriteString(text)
			break
		}
		b.WriteString(text[:i])
		text = text[i+1:]
		if strings.HasPrefix(text, "$") {
			b.WriteByte('$')
			text = text[1:]
			continue
		}
		if !strings.HasPrefix(text, "{") {
			b.WriteByte('$')
			continue
		}
		word, rest, ok := strings.Cut(text[1:], "}")
		if !ok || strings.ContainsAny(word, "${") {
			r.issue(field, "bad_reference")
			return ""
		}
		text = rest
		token, fallback, optional := strings.Cut(word, ":-")
		n := len(r.report.Issues)
		value, found := r.lookup(token, field, chain)
		if !found {
			if len(r.report.Issues) != n {
				return ""
			}
			if !optional {
				r.issue(field, "missing", append(chain, token)...)
				return ""
			}
			value = fallback
		}
		if b.Len()+len(value) > 65536 {
			r.issue(field, "expansion_limit")
			return ""
		}
		b.WriteString(value)
	}
	if b.Len() > 65536 || strings.ContainsRune(b.String(), 0) {
		r.issue(field, "invalid_text")
		return ""
	}
	return b.String()
}

func (r *resolver) environment() {
	for _, k := range sortedMap(r.env) {
		ref := r.env[k]
		name := r.keys[k]
		field := "environment." + k
		view := environmentView{Key: name, Origin: ref.origin, Mode: ref.mode}
		var v string
		switch ref.mode {
		case "inherit":
			if r.host.Environment != nil {
				v, view.Available = r.host.Environment(name)
			}
			if !view.Available {
				r.issue(field, "missing_environment")
			}
		case "secret":
			view.Alias = ref.text
			var rev string
			if r.host.Secret != nil {
				v, rev, view.Available = r.host.Secret(r.input.ID, r.report.Account, ref.text)
			}
			if !view.Available || v == "" || rev == "" {
				view.Available = false
				r.issue(field, "missing_secret")
			} else {
				r.revisions[name] = rev
			}
		case "unset":
		default:
			n := len(r.report.Issues)
			v = r.expand(ref.text, field, []string{"env." + k})
			view.Available = len(r.report.Issues) == n
			if v == "" && view.Available {
				view.Mode = "empty"
			}
		}
		if view.Available {
			if strings.ContainsRune(v, 0) {
				r.issue(field, "invalid_text")
			} else {
				r.values[name] = v
			}
		}
		r.report.Environment = append(r.report.Environment, view)
	}
}

func profilePath(p string, windows bool) bool {
	if len(p) == 0 || strings.ContainsAny(p, "\x00\n\r") {
		return false
	}
	if windows {
		if len(p) < 3 || !((p[0] >= 'a' && p[0] <= 'z') || (p[0] >= 'A' && p[0] <= 'Z')) || p[1] != ':' || p[2] != '\\' || strings.ContainsAny(p[2:], `/:*?"<>|`) {
			return false
		}
		p = p[3:]
	} else {
		if p[0] != '/' {
			return false
		}
		p = p[1:]
	}
	if p == "" {
		return true
	}
	sep := "/"
	if windows {
		sep = "\\"
	}
	for _, part := range strings.Split(p, sep) {
		if part == "" || part == "." || part == ".." || windows && (strings.HasSuffix(part, ".") || strings.HasSuffix(part, " ")) {
			return false
		}
	}
	return true
}

func quoteToken(s string, windows bool) string {
	if !windows {
		return "'" + strings.ReplaceAll(s, "'", "'\\''") + "'"
	}
	// Quote for the Windows native argv parser. Display only, never cmd.exe.
	var b strings.Builder
	b.WriteByte('"')
	slashes := 0
	for _, ch := range s {
		if ch == '\\' {
			slashes++
			continue
		}
		if ch == '"' {
			b.WriteString(strings.Repeat("\\", slashes+1))
		}
		b.WriteString(strings.Repeat("\\", slashes))
		slashes = 0
		b.WriteRune(ch)
	}
	b.WriteString(strings.Repeat("\\", 2*slashes))
	b.WriteByte('"')
	return b.String()
}

func (r *resolver) public(field, raw string) string {
	v := r.expand(raw, field, nil)
	if secretPattern.MatchString(v) {
		r.issue(field, "use_secret_reference")
		return ""
	}
	return v
}

func (r *resolver) validate() {
	o := &r.report
	win := r.host.OS == "windows"
	if len(o.Args) > 256 || len(r.env) > 256 || len(r.vars) > 256 || len(o.Roots) > 32 || len(o.Options) > 128 || len(r.input.Inputs) > 128 {
		r.issue("profile", "limit")
		return
	}
	if !slices.Contains([]string{"existing", "binary", "npx", "uvx", "adapter"}, o.Runtime) {
		r.issue("runtime", "unsupported")
		o.Runtime = ""
	}
	p := o.Protocol
	if p.Preferred < 1 || p.Preferred > 2 || len(p.Allowed) < 1 || len(p.Allowed) > 2 || !slices.Contains(p.Allowed, p.Preferred) ||
		(len(p.Allowed) == 2 && (!slices.Contains(p.Allowed, 1) || !slices.Contains(p.Allowed, 2))) {
		r.issue("protocol", "unsupported")
	}
	if r.project != "" && !profilePath(r.project, win) {
		r.issue("project", "absolute_path_required")
	}
	for _, k := range sortedMap(r.vars) {
		r.lookup("var."+k, "variables."+k, nil)
	}
	r.environment()
	o.Program = r.public("program", o.Program)
	if o.Origins["cwd"] == "default" {
		o.Cwd = r.project
	} else {
		o.Cwd = r.public("cwd", o.Cwd)
	}
	if len(o.Context) > 16 {
		r.issue("context", "limit")
		o.Context = nil
	}
	contextSize := 0
	for i, block := range o.Context {
		if !validID(block.Name) || !authText(block.Revision, 128) || secretPattern.MatchString(block.Name+block.Revision) {
			r.issue("context", "invalid_name")
		}
		o.Context[i].Text = r.public("context", block.Text)
		if strings.TrimSpace(o.Context[i].Text) == "" {
			r.issue("context", "empty")
		}
		o.Context[i].Revision = hashKey(block.Name, o.Context[i].Text)
		contextSize += len(o.Context[i].Text)
	}
	if contextSize > 128<<10 {
		r.issue("context", "limit")
	}
	if in := o.Instructions; in != nil {
		if in.Mode != "append" && in.Mode != "override" || len(in.Blocks) == 0 || len(in.Blocks) > 32 {
			r.issue("systemPrompt", "invalid_mode")
		}
		sum := 0
		for i, text := range in.Blocks {
			in.Blocks[i] = r.public("systemPrompt", text)
			if strings.TrimSpace(in.Blocks[i]) == "" {
				r.issue("systemPrompt", "empty")
			}
			sum += len(in.Blocks[i])
		}
		if sum > 128<<10 {
			r.issue("systemPrompt", "limit")
		}
	}
	o.Model = r.public("model", o.Model)
	o.ConfigFile = r.public("configFile", o.ConfigFile)
	if !profilePath(o.Program, win) {
		r.issue("program", "absolute_path_required")
	}
	if win && !strings.HasSuffix(strings.ToLower(o.Program), ".exe") {
		r.issue("program", "native_launcher_required")
	}
	if !profilePath(o.Cwd, win) {
		r.issue("cwd", "absolute_path_required")
	}
	if o.ConfigFile != "" && !profilePath(o.ConfigFile, win) {
		r.issue("configFile", "absolute_path_required")
	}
	for i, path := range o.Roots {
		field := fmt.Sprintf("roots.%d", i)
		o.Roots[i] = r.public(field, path)
		if !profilePath(o.Roots[i], win) {
			r.issue(field, "absolute_path_required")
		}
	}
	seen := map[string]bool{}
	for i, option := range o.Options {
		if option.ID == "" || len(option.ID) > 256 || len(option.Choice) > 1024 || seen[option.ID] ||
			(option.Value == nil) == (option.Choice == "") || strings.ContainsRune(option.ID+option.Choice, 0) ||
			sensitiveName.MatchString(option.ID) || secretPattern.MatchString(option.Choice) {
			r.issue(fmt.Sprintf("options.%d", i), "invalid_choice")
			o.Options[i] = OptionDefault{}
		}
		seen[option.ID] = true
	}
	parts := []string{quoteToken(o.Program, win)}
	size := len(o.Program) + len(o.Cwd)
	expectSecret := false
	for i, a := range o.Args {
		field := fmt.Sprintf("args.%d", i)
		v := r.public(field, a)
		if expectSecret || strings.HasPrefix(v, "-") && sensitiveName.MatchString(strings.SplitN(v, "=", 2)[0]) {
			r.issue(field, "use_secret_reference")
			expectSecret = !expectSecret && !strings.Contains(v, "=")
			v = ""
		}
		o.Args[i] = v
		size += len(v) + 1
		parts = append(parts, quoteToken(v, win))
	}
	envUnits := 1
	for k, v := range r.values {
		size += len(k) + len(v) + 2
		envUnits += len(utf16.Encode([]rune(k+v))) + 2
	}
	illustration := strings.Join(parts, " ")
	if size > 96<<10 || win && (len(utf16.Encode([]rune(illustration))) >= 32767 || envUnits > 32767) {
		r.issue("profile", "command_too_long")
	}
	if len(o.Issues) == 0 {
		o.Illustration = illustration
	}
}

func (r *resolver) resolve() error {
	q := r.input
	var doc profileDocument
	if !aliasPattern.MatchString(q.ID) || q.ID == "fixture" || q.Revision == 0 || len(q.Document) > 256<<10 || len(q.Once) > 64<<10 ||
		!validJSON(q.Document) || q.Document.Kind() != '{' || json.Unmarshal(q.Document, &doc) != nil ||
		doc.Format != 1 || strings.TrimSpace(doc.Label) == "" || len(doc.Label) > 512 || len(doc.Presets) > 64 {
		return ErrDenied
	}
	if doc.Account == "" {
		doc.Account = "no-login"
	}
	if !aliasPattern.MatchString(doc.Account) || secretPattern.MatchString(doc.Account) {
		return ErrDenied
	}
	// Source metadata can only restrict a launch. The managed store
	// independently checks the actual leased release.
	if doc.Source.Kind() == '{' {
		var source rollout.Release
		if json.Unmarshal(doc.Source, &source) == nil {
			r.source = source
		}
	}
	r.project = q.Project
	r.separator = "/"
	r.pathSeparator = ":"
	if r.host.OS == "windows" {
		r.separator = "\\"
		r.pathSeparator = ";"
	}
	r.report = ProfileReport{Managed: doc.Managed, Host: r.host.Host, Platform: r.host.OS + "/" + r.host.CPU, Revision: q.Revision, Account: doc.Account,
		Runtime: "existing", Cwd: "${workspace.path}", Protocol: ProfileProtocol{Preferred: 1, Allowed: []int{1}},
		Origins:  map[string]string{"runtime": "default", "cwd": "default", "protocol": "default"},
		Policies: map[string]bool{}, Timeouts: map[string]int{}}
	r.apply(doc.Registry, "registry")
	r.apply(doc.Template, "template")
	r.apply(doc.layer, "profile")
	if project, ok := doc.Presets[q.Project]; ok && q.Project != "" {
		r.apply(project, "project")
	}
	r.apply(doc.Session, "session")
	if len(q.Once) > 0 {
		var once layer
		if !validJSON(q.Once) || q.Once.Kind() != '{' || json.Unmarshal(q.Once, &once, json.RejectUnknownMembers(true)) != nil {
			return ErrDenied
		}
		r.apply(once, "once")
	}
	r.validate()
	return nil
}

// resolveProfile is side-effect free. The supplied environment and vault are
// consulted only for explicitly selected names. Never serialize Launch or its
// resolved environment into the public report or a journal.
func resolveProfile(host profileHost, input ProfileInput) (ProfileReport, Launch, error) {
	r := &resolver{host: host, input: input, budget: 65536, vars: map[string]reference{}, env: map[string]reference{},
		keys: map[string]string{}, values: map[string]string{}, revisions: map[string]string{}, resolved: map[string]string{}}
	if e := r.resolve(); e != nil {
		return ProfileReport{}, Launch{}, e
	}
	rep := r.report
	if len(rep.Issues) > 0 {
		// Do not return unvalidated values on any failure, including limits.
		rep.Context = nil
		rep.Instructions = nil
		rep.Args = nil
		rep.Program = ""
		rep.Cwd = ""
		rep.ConfigFile = ""
		rep.Model = ""
		rep.Options = nil
		rep.Roots = nil
		rep.Illustration = ""
		return rep, Launch{}, nil
	}
	// Bind all document and override fields (including unknown fields), target
	// facts, resolved inheritance and secret revisions. No credential bytes
	// form part of the public fingerprint.
	pub := map[string]string{}
	for k, v := range r.values {
		if _, sensitive := r.revisions[k]; !sensitive {
			pub[k] = v
		}
	}
	canonical, err := json.Marshal([]any{input, rep, pub, r.revisions}, json.Deterministic(true))
	if err != nil {
		return ProfileReport{}, Launch{}, ErrDenied
	}
	rep.Fingerprint = hashKey(string(canonical))
	pref := Stable
	if rep.Protocol.Preferred == 2 {
		pref = PreviewOnly
		if slices.Contains(rep.Protocol.Allowed, 1) {
			pref = PreferPreview
		}
	}
	return rep, Launch{
		source: r.source, Program: rep.Program, Workspace: rep.Cwd, Args: slices.Clone(rep.Args), Env: r.values,
		Account: rep.Account, Profile: input.ID, Revision: input.Revision, Preference: pref,
		Settings: &rep,
	}, nil
}
