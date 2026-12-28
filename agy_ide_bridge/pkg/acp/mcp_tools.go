package acp

import (
	"context"
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"slices"
	"strings"
	"time"
)

func mcpResult(text string, fail bool) jsontext.Value {
	return encode(map[string]any{"content": []any{map[string]string{"type": "text", "text": text}}, "isError": fail})
}

func appMCPTool(name string) jsontext.Value {
	type obj = map[string]any
	properties := obj{}
	required := []string{}
	description := ""
	switch name {
	case "session_status":
		description = "Read the current ACP session dialect and work status for this project."
	case "read_text_file", "write_text_file":
		properties["path"] = obj{"type": "string", "description": "Absolute path inside the reviewed project."}
		required = append(required, "path")
		if name == "read_text_file" {
			description = "Request a reviewed UTF-8 text range. Lines start at one."
			properties["line"] = obj{"type": "integer", "minimum": 1}
			properties["limit"] = obj{"type": "integer", "minimum": 0}
		} else {
			description = "Ask the user to review creation or replacement of a UTF-8 file."
			properties["content"] = obj{"type": "string"}
			required = append(required, "content")
		}
	case "run_command":
		description = "Ask the user to review a command. Returns bounded plain output and observed exit status."
		properties["command"] = obj{"type": "string"}
		properties["args"] = obj{"type": "array", "items": obj{"type": "string"}}
		properties["cwd"] = obj{"type": "string"}
		properties["env"] = obj{"type": "array", "items": obj{"type": "object", "properties": obj{"name": obj{"type": "string"}, "value": obj{"type": "string"}}, "required": []string{"name", "value"}, "additionalProperties": false}}
		properties["outputByteLimit"] = obj{"type": "integer", "minimum": 0, "maximum": maxTerminalBytes}
		required = append(required, "command")
	default:
		return nil
	}
	return encode(obj{"name": name, "description": description, "inputSchema": obj{"type": "object", "properties": properties, "required": required, "additionalProperties": false}})
}

func (g *mcpGrant) listUpstream(ctx context.Context, up mcpUpstream) (map[string]jsontext.Value, string) {
	type obj = map[string]any
	spec := g.spec.public
	allowed := make(map[string]jsontext.Value)
	seen := map[string]bool{}
	next := ""
	total := 0
	partial := false
	for page := 0; page < 16; page++ {
		params := obj{}
		if next != "" {
			params["cursor"] = next
		}
		data, e := up.Request(ctx, "tools/list", encode(params))
		if errors.Is(e, errMCPCredential) {
			return nil, "credential"
		}
		var answer struct {
			Tools []jsontext.Value `json:"tools"`
			Next  string           `json:"nextCursor"`
		}
		if e != nil || json.Unmarshal(data, &answer) != nil {
			return nil, "missing_tools"
		}
		for _, raw := range answer.Tools {
			var item struct {
				Name        string         `json:"name"`
				Description string         `json:"description"`
				Input       jsontext.Value `json:"inputSchema"`
				Output      jsontext.Value `json:"outputSchema"`
			}
			if len(raw) > 128<<10 || json.Unmarshal(raw, &item) != nil || !mcpToolName.MatchString(item.Name) ||
				item.Input.Kind() != '{' || seen[item.Name] {
				partial = true
				continue
			}
			seen[item.Name] = true
			if slices.Contains(spec.Exclude, item.Name) || len(spec.Allow) > 0 && !slices.Contains(spec.Allow, item.Name) {
				continue
			}
			if mcpDelegation(item.Name) {
				partial = true
				continue
			}
			if total+len(raw) > 1<<20 || len(allowed) >= 256 {
				partial = true
				continue
			}
			total += len(raw)
			out := obj{"name": item.Name, "description": item.Description, "inputSchema": item.Input}
			if item.Output.Kind() == '{' {
				out["outputSchema"] = item.Output
			}
			allowed[item.Name] = encode(out)
		}
		if answer.Next == "" {
			break
		}
		if next == answer.Next || !validID(answer.Next) || page == 15 {
			partial = true
			break
		}
		next = answer.Next
	}
	if len(allowed) == 0 {
		return allowed, "missing_tools"
	}
	if partial || len(spec.Allow) > 0 && len(allowed) != len(spec.Allow) {
		return allowed, "partial"
	}
	return allowed, ""
}

func mcpDelegation(name string) bool {
	id := strings.ReplaceAll(strings.ReplaceAll(strings.ToLower(name), "-", "_"), ".", "_")
	for _, word := range []string{"delegate", "spawn_agent", "spawn_subagent", "create_subagent", "assign_agent", "antigem_agent", "assign_task", "start_agent", "run_agent"} {
		if strings.Contains(id, word) {
			return true
		}
	}
	return false
}

func (g *mcpGrant) initialize(ctx context.Context, params jsontext.Value) (jsontext.Value, error) {
	var request struct {
		Version string `json:"protocolVersion"`
	}
	if json.Unmarshal(params, &request) != nil || request.Version == "" {
		return nil, ErrProtocol
	}
	if !mcpVersions[request.Version] {
		request.Version = mcpVersion
	}
	g.mu.Lock()
	if g.started || g.status.Revoked {
		g.mu.Unlock()
		return nil, ErrStale
	}
	g.started = true
	g.mu.Unlock()
	var up mcpUpstream
	var tools map[string]jsontext.Value
	var issue string
	if g.spec.app != "" {
		tools = map[string]jsontext.Value{g.spec.app: appMCPTool(g.spec.app)}
	} else {
		limited, cancel := context.WithTimeout(ctx, 18*time.Second)
		defer cancel()
		x, e := g.connect(limited)
		if e != nil {
			g.issue("launch")
			return nil, e
		}
		up = x
		init, e := x.Request(limited, "initialize", encode(map[string]any{"protocolVersion": mcpVersion, "capabilities": struct{}{}, "clientInfo": map[string]string{"name": "AntiGem", "version": g.manager.cfg.Version}}))
		var reply struct {
			Protocol     string `json:"protocolVersion"`
			Capabilities struct {
				Tools jsontext.Value `json:"tools"`
			} `json:"capabilities"`
		}
		if e != nil || json.Unmarshal(init, &reply) != nil || !mcpVersions[reply.Protocol] {
			if errors.Is(e, errMCPCredential) {
				g.issue("credential")
			} else {
				g.issue("launch")
			}
			x.Close()
			return nil, ErrMCP
		}
		if _, e = x.Request(limited, "notifications/initialized", encode(struct{}{})); e != nil {
			g.issue("launch")
			x.Close()
			return nil, e
		}
		if reply.Capabilities.Tools.Kind() != '{' {
			issue = "missing_tools"
		} else {
			tools, issue = g.listUpstream(limited, x)
		}
	}
	g.mu.Lock()
	if g.status.Revoked || g.ctx.Err() != nil {
		g.mu.Unlock()
		if up != nil {
			up.Close()
		}
		return nil, ErrStale
	}
	g.status.Issue = issue
	g.status.Tools = sortedMap(tools)
	g.tools = tools
	g.upstream = up
	g.protocol = request.Version
	g.session = rand.Text()
	g.mu.Unlock()
	return encode(map[string]any{"protocolVersion": request.Version, "capabilities": map[string]any{"tools": struct{}{}}, "serverInfo": map[string]string{"name": g.spec.public.Name, "version": g.manager.cfg.Version}}), nil
}

func (g *mcpGrant) respond(ctx context.Context, f frame) frame {
	ok := func(value jsontext.Value) frame { return frame{ID: f.ID, Result: value} }
	reject := func(code int) frame { return rpcError(f.ID, code) }
	if !g.current(false) {
		return reject(-32800)
	}
	switch f.Method {
	case "ping":
		return ok(encode(struct{}{}))
	case "initialize":
		reply, e := g.initialize(ctx, f.Params)
		if e != nil {
			return reject(-32603)
		}
		return ok(reply)
	}
	g.mu.Lock()
	ready := g.status.Initialized && !g.status.Revoked
	tools, up := g.tools, g.upstream
	g.mu.Unlock()
	if !ready {
		return reject(-32600)
	}
	switch f.Method {
	case "tools/list":
		if f.Params != nil {
			var p struct {
				Cursor string `json:"cursor"`
			}
			if json.Unmarshal(f.Params, &p) != nil || p.Cursor != "" {
				return reject(-32602)
			}
		}
		items := []jsontext.Value{}
		for _, k := range sortedMap(tools) {
			items = append(items, tools[k])
		}
		return ok(encode(map[string]any{"tools": items}))
	case "tools/call":
		var p struct {
			Name string         `json:"name"`
			Args jsontext.Value `json:"arguments"`
		}
		if json.Unmarshal(f.Params, &p) != nil || tools[p.Name] == nil || mcpDelegation(p.Name) {
			return reject(-32602)
		}
		if p.Args == nil {
			p.Args = encode(struct{}{})
		}
		if p.Args.Kind() != '{' || len(p.Args) > 512<<10 {
			return reject(-32602)
		}
		if !g.current(true) {
			return reject(-32800)
		}
		var result jsontext.Value
		var e error
		if g.spec.app != "" {
			result, e = g.appCall(ctx, p.Name, p.Args)
		} else if up != nil {
			result, e = up.Request(ctx, "tools/call", encode(map[string]any{"name": p.Name, "arguments": p.Args}))
		} else {
			return reject(-32601)
		}
		if !g.current(true) || ctx.Err() != nil {
			return reject(-32800)
		}
		var response struct {
			Content    []jsontext.Value `json:"content"`
			Structured jsontext.Value   `json:"structuredContent"`
			IsError    bool             `json:"isError"`
		}
		if e != nil || json.Unmarshal(result, &response) != nil || response.Content == nil {
			if errors.Is(e, errMCPCredential) {
				g.issue("credential")
			} else {
				g.issue("tool_failed")
			}
			return ok(mcpResult("The selected service could not complete this request. Review its status in AntiGem.", true))
		}
		g.mu.Lock()
		if !response.IsError {
			g.status.Calls++
		} else {
			g.status.Issue = "tool_failed"
		}
		g.mu.Unlock()
		// An upstream result cannot call back into the client, confer
		// permissions or introduce unreviewed response extensions.
		return ok(encode(response))
	default:
		return reject(-32601)
	}
}
