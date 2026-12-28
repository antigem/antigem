package acp

import (
	"bufio"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"
)

func runOptionsPeer() int {
	type obj = map[string]any
	in := bufio.NewReader(os.Stdin)
	v := 1
	key, group := "id", "group"
	model := "basic"
	fast := false
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	update := func(payload obj) {
		send(frame{Method: "session/update", Params: encode(obj{"sessionId": "settings", "update": payload})})
	}
	config := func() []obj {
		opts := []obj{{key: "new-engine", "name": "Engine", "type": "select", "category": "model", "currentValue": model,
			"options": []obj{{group: "group-a", "name": "Local models", "options": []obj{{"value": "basic", "name": "Standard"}, {"value": "turbo", "name": "Fastest"}}}}},
			{key: "new-feature", "type": "boolean", "category": "future", "currentValue": fast, "name": "Auto focus"}}
		if model == "basic" {
			opts = append(opts, obj{key: "intensity", "name": "Effort", "category": "thought_level", "type": "select", "currentValue": "low",
				"options": []obj{{"value": "low", "name": "Low"}}})
		}
		return opts
	}
	commands := func(name string) []obj {
		cmd := obj{"name": name, "description": "Example command", "input": obj{"hint": "File or folder"}}
		if v == 2 {
			cmd["type"] = "command"
			cmd["input"] = obj{"type": "text", "hint": "File or folder"}
		}
		return []obj{cmd}
	}
	for {
		raw, e := readFrame(in, 2<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(raw, &m) != nil {
			return 1
		}
		var q struct {
			Version int              `json:"protocolVersion"`
			Cwd     string           `json:"cwd"`
			Options []jsontext.Value `json:"configOptions"`
			ID      string           `json:"configId"`
			Kind    string           `json:"type"`
			Value   jsontext.Value   `json:"value"`
			System  struct {
				Mode    string `json:"mode"`
				Content []struct {
					Text string `json:"text"`
				} `json:"content"`
			} `json:"systemPrompt"`
			Prompt []struct {
				Text string `json:"text"`
			} `json:"prompt"`
		}
		if json.Unmarshal(m.Params, &q) != nil {
			return 2
		}
		reply := func(value any) { send(frame{ID: m.ID, Result: encode(value)}) }
		switch m.Method {
		case "initialize":
			v = q.Version
			caps := obj{"options": obj{}, "systemPrompt": obj{}, "additionalDirectories": obj{}}
			if v == 2 {
				key, group = "configId", "groupId"
				reply(obj{"protocolVersion": v, "info": obj{"name": "Options lab", "version": "1"}, "capabilities": obj{"session": caps}})
			} else {
				reply(obj{"protocolVersion": v, "agentCapabilities": obj{"sessionCapabilities": caps}})
			}
		case "session/options":
			if q.Cwd == "" {
				return 3
			}
			reply(obj{"configOptions": config()})
		case "session/new":
			if q.System.Mode != "" && (q.System.Mode != "append" || len(q.System.Content) != 1 || q.System.Content[0].Text != "Review changes") {
				return 4
			}
			prev := -1
			for _, raw := range q.Options {
				var item struct {
					ID    string         `json:"configId"`
					Kind  string         `json:"type"`
					Value jsontext.Value `json:"value"`
				}
				if json.Unmarshal(raw, &item) != nil {
					return 5
				}
				idx := map[string]int{"new-engine": 0, "new-feature": 1, "intensity": 2}[item.ID]
				if idx <= prev {
					return 6
				}
				prev = idx
				if item.ID == "new-feature" {
					if item.Kind != "boolean" || json.Unmarshal(item.Value, &fast) != nil {
						return 7
					}
				} else if v == 2 && item.Kind != "id" || v == 1 && item.Kind != "" {
					return 8
				}
			}
			// Deliberately ignore a requested model to force reconciliation.
			update(obj{"sessionUpdate": "available_commands_update", "availableCommands": commands("earlier")})
			data := obj{"sessionId": "settings", "configOptions": config()}
			if v == 2 {
				data["availableCommands"] = commands("new-command")
			}
			reply(data)
		case "session/set_config_option":
			switch q.ID {
			case "new-engine":
				if v == 2 && q.Kind != "id" || v == 1 && q.Kind != "" || json.Unmarshal(q.Value, &model) != nil {
					return 9
				}
			case "new-feature":
				if q.Kind != "boolean" || json.Unmarshal(q.Value, &fast) != nil {
					return 10
				}
			default:
				send(rpcError(m.ID, -32602))
				continue
			}
			reply(obj{"configOptions": config()})
			update(obj{"sessionUpdate": "available_commands_update", "availableCommands": []obj{}})
		case "session/prompt":
			if len(q.Prompt) < 1 || !strings.HasPrefix(q.Prompt[0].Text, "/") {
				return 11
			}
			if os.Getenv("EXPECT_CONTEXT") == "yes" && (len(q.Prompt) != 2 || q.Prompt[1].Text != "Hand-picked note") {
				return 12
			}
			update(obj{"sessionUpdate": "available_commands_update", "availableCommands": commands("mid-turn")})
			if v == 1 {
				reply(obj{"stopReason": "end_turn"})
			} else {
				reply(obj{"messageId": "cmd"})
				update(obj{"sessionUpdate": "state_update", "state": "running"})
				update(obj{"sessionUpdate": "user_message_chunk", "messageId": "cmd", "content": obj{"type": "text", "text": q.Prompt[0].Text}})
				update(obj{"sessionUpdate": "state_update", "state": "idle", "stopReason": "end_turn"})
			}
		default:
			if m.ID != nil {
				send(rpcError(m.ID, -32601))
			}
		}
	}
}

func controlsLab(t *testing.T, pref Preference, mode string) (*hostLab, Viewer) {
	t.Helper()
	l := host(t)
	value := true
	l.spec.Args = []string{"--acp-options-peer"}
	l.spec.Preference = pref
	l.spec.Env["EXPECT_CONTEXT"] = "yes"
	l.spec.Features.BooleanOptions = true
	l.spec.Settings = &ProfileReport{Fingerprint: "checked", Instructions: &SystemInstructions{Mode: mode, Blocks: []string{"Review changes"}},
		Context: []ContextBlock{{Name: "local", Text: "Hand-picked note"}},
		Options: []OptionDefault{{ID: "new-feature", Value: &value}, {ID: "new-engine", Choice: "turbo", Required: true}}}
	l.a.Fingerprint = "checked"
	return l, l.start()
}

func TestSessionControlsAndDependentOptions(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l, v := controlsLab(t, pref, "append")
		m, ctx := l.m, t.Context()
		if _, e := m.createSession(ctx, v, l.a); e != nil {
			t.Fatal(e)
		}
		data, e := m.sessionInitial(v, "local")
		view := data.Controls
		if e != nil || !view.Held || len(view.Ignored) != 1 || len(view.Options) != 3 || len(view.Commands) != 1 ||
			view.Options[0].Choices[0].Group != "group-a" || string(view.Options[1].Value) != "true" {
			t.Fatal("bad initial", view, e)
		}
		want := "earlier"
		if pref == PreviewOnly {
			want = "new-command"
		}
		if view.Commands[0].Name != want || view.Commands[0].Hint != "File or folder" {
			t.Fatal("snapshot did not supersede old commands")
		}
		if e := m.submit(v, "local", "held", "/never"); !errors.Is(e, ErrControls) {
			t.Fatal("ignored required setting", e)
		}
		if _, err := m.control(ctx, v, "local", "session_config", "invalid", ControlRequest{view.Revision, "new-engine", encode("Fastest")}); !errors.Is(err, ErrControls) {
			t.Fatal("submitted label")
		}
		selected, e := m.control(ctx, v, "local", "session_config", "change", ControlRequest{view.Revision, "new-engine", encode("turbo")})
		if e != nil || selected.Held || len(selected.Options) != 2 || len(selected.Missing) != 1 || selected.Missing[0] != "intensity" {
			t.Fatal(selected, e)
		}
		if _, e = m.control(ctx, v, "local", "session_config", "stale", ControlRequest{view.Revision, "new-feature", encode(false)}); !errors.Is(e, ErrControls) {
			t.Fatal("stale revision")
		}
		deadline := time.Now().Add(2 * time.Second)
		for {
			current, e := m.control(ctx, v, "local", "session_controls", "", ControlRequest{})
			if e != nil {
				t.Fatal(e)
			}
			if len(current.Commands) == 0 {
				break
			}
			if time.Now().After(deadline) {
				t.Fatal("commands not cleared")
			}
			time.Sleep(time.Millisecond)
		}
		if e = m.submit(v, "local", "sent", "/new-command  preserve spaces"); e != nil {
			t.Fatal(e)
		}
		for {
			current, e := m.control(ctx, v, "local", "session_controls", "", ControlRequest{})
			if e != nil {
				t.Fatal(e)
			}
			if len(current.Commands) == 1 && current.Commands[0].Name == "mid-turn" {
				break
			}
			if time.Now().After(deadline) {
				t.Fatal("missing mid-turn command")
			}
			time.Sleep(time.Millisecond)
		}
	}
}

func TestUnknownSettingsAndCommandFallback(t *testing.T) {
	v := Peer{Version: 2}
	raw := jsontext.Value(`[{"configId":"x","name":"X","type":"new-value","currentValue":{}}]`)
	items, e := decodeOptions(raw, v, false)
	if e != nil || len(items) != 1 || items[0].allows(encode("1")) {
		t.Fatal("invented write", e)
	}
	commands, e := decodeCommands(jsontext.Value(`[{"type":"future","name":"omit","description":"2"},{"type":"command","name":"look","description":"desc","input":{"type":"next"}}]`), 2)
	if e != nil || len(commands) != 1 || commands[0].Name != "look" || !commands[0].Argument {
		t.Fatal("future mapping", e)
	}
	for _, row := range []string{
		`[{"configId":"x","type":"select","name":"x","currentValue":"a","options":[]}]`,
		`[{"configId":"x","type":"boolean","name":"x","currentValue":"true"}]`,
		`[{"configId":"x","type":"boolean","name":"x","currentValue":false},{"configId":"x","type":"boolean","name":"x","currentValue":true}]`,
		`[{"configId":"x","type":"select","name":"x","currentValue":"a","options":[{"value":"a","name":"A"},{"groupId":"b","name":"B","options":[{"value":"b","name":"B"}]}]}]`,
		`null`,
	} {
		if _, e := decodeOptions(jsontext.Value(row), v, true); e == nil {
			t.Fatal("invalid options accepted", row)
		}
	}
	for _, name := range []string{"space here", "/with-slash", ""} {
		if _, e := decodeCommands(encode([]map[string]string{{"type": "command", "name": name, "description": "d"}}), 2); e == nil {
			t.Fatal("bad command", name)
		}
	}
	if _, e = decodeOptions(jsontext.Value(`[{"id":"x","type":"boolean","name":"x","currentValue":false}]`), Peer{Version: 1}, false); e == nil {
		t.Fatal("no capability")
	}
	legacy, e := optionFields(jsontext.Value(`{"modes":{"currentModeId":"a","availableModes":[{"id":"a","name":"A"}]}}`), Peer{Version: 1}, true)
	if e != nil || len(legacy) != 1 || !legacy[0].Legacy {
		t.Fatal("mode fallback")
	}
}

func TestOverrideAndContextBoundaries(t *testing.T) {
	l, v := controlsLab(t, PreviewOnly, "override")
	if _, e := l.m.createSession(t.Context(), v, l.a); !errors.Is(e, ErrInstructions) {
		t.Fatal("unsupported override", e)
	}
	q := ProfileInput{ID: "a", Revision: 1, Project: "/p", Document: jsontext.Value(`{"formatVersion":1,"label":"a","program":"/bin/agent","presets":{"/p":{"systemPrompt":{"mode":"override","blocks":["untrusted"]}}}}`)}
	out, _, e := resolveProfile(profileHost{OS: "linux"}, q)
	if e != nil || len(out.Issues) == 0 || out.Instructions != nil {
		t.Fatal("untrusted system input")
	}
}

func TestOptionsScale(t *testing.T) {
	var raw []map[string]any
	for i := range 1000 {
		raw = append(raw, map[string]any{"configId": fmt.Sprint(i), "type": "boolean", "name": "feature", "currentValue": false})
	}
	options, e := decodeOptions(encode(raw), Peer{Version: 2}, false)
	if e != nil || len(options) != 1000 || options[999].ID != "999" {
		t.Fatal("lost options")
	}
}

func TestControlRefreshAndExplicitAcceptance(t *testing.T) {
	l, v := controlsLab(t, PreviewOnly, "append")
	ctx := t.Context()
	if _, e := l.m.createSession(ctx, v, l.a); e != nil {
		t.Fatal(e)
	}
	current, e := l.m.control(ctx, v, "local", "session_controls", "", ControlRequest{})
	if e != nil || !current.Held {
		t.Fatal("missing initial hold", e)
	}
	ack, e := l.m.control(ctx, v, "local", "session_accept", "confirm", ControlRequest{Revision: current.Revision})
	if e != nil || ack.Held || ack.Revision <= current.Revision {
		t.Fatal("acknowledgment", e)
	}
	if _, e = l.m.control(ctx, v, "local", "session_accept", "stale", ControlRequest{Revision: current.Revision}); e != ErrControls {
		t.Fatal("old control changed state")
	}
	moved, e := l.m.transfer(v, "local")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.control(ctx, v, "local", "session_controls", "", ControlRequest{}); !errors.Is(e, ErrStale) {
		t.Fatal("stale snapshot")
	}
	after, e := l.m.control(ctx, moved, "local", "session_controls", "", ControlRequest{})
	if e != nil || after.Revision != ack.Revision || after.Held {
		t.Fatal("fresh snapshot", e)
	}
	c := Conn{peer: Peer{Version: 2}}
	c.controls.session = "root"
	raw := jsontext.Value(`{"sessionId":"root","update":{"sessionUpdate":"config_option_update","configOptions":[{"type":"boolean","configId":"new","name":"New","currentValue":true}]}}`)
	if c.controlsUpdate(raw) != nil || len(c.controls.view.Options) != 1 {
		t.Fatal("unknown label")
	}
	if c.controlsUpdate(jsontext.Value(`{"sessionId":"root","update":{"sessionUpdate":"config_option_update","configOptions":[]}}`)) != nil ||
		len(c.controls.view.Options) != 0 || len(c.controls.view.Missing) != 1 {
		t.Fatal("ignored empty update")
	}
}
