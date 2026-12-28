package acp

import (
	"bufio"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"io"
)

// This example supplies the preview session group and keeps a bounded
// in-memory replay only for the lifetime of this isolated process.
func previewFixture(reader *bufio.Reader, send func(frame) bool, initID jsontext.Value) int {
	const session = "local-example"
	if !send(frame{ID: initID, Result: jsontext.Value(`{"protocolVersion":2,"info":{"name":"AntiGem example","version":"2"},"capabilities":{"session":{}}}`)}) {
		return 1
	}
	type object = map[string]any
	var history []jsontext.Value
	seen := map[string]string{}
	var workspace, permission, tool, reply string
	active := false
	update := func(v object, retain bool) bool {
		b := encode(object{"sessionId": session, "update": v})
		if retain {
			history = append(history, b)
		}
		return send(frame{Method: "session/update", Params: b})
	}
	state := func(phase, reason string) bool {
		v := object{"sessionUpdate": "state_update", "state": phase, "background": []any{}}
		if reason != "" {
			v["stopReason"] = reason
		}
		return update(v, false)
	}
	stop := func() bool {
		if permission == "" {
			return true
		}
		if !send(frame{Method: "$/cancel_request", Params: encode(object{"requestId": permission})}) {
			return false
		}
		permission = ""
		return update(object{"sessionUpdate": "tool_call_update", "toolCallId": tool, "status": "cancelled"}, true) && state("idle", "cancelled")
	}
	var count, used int
	for {
		b, e := readFrame(reader, 2<<20)
		if e == io.EOF {
			return 0
		}
		if e != nil {
			return 1
		}
		var msg frame
		if json.Unmarshal(b, &msg) != nil || msg.RPC != "2.0" {
			return 1
		}
		respond := func(v object) bool { return send(frame{ID: msg.ID, Result: encode(v)}) }
		fail := func(code int) bool { return msg.ID == nil || send(rpcError(msg.ID, code)) }
		var p struct {
			ID     string           `json:"sessionId"`
			Cwd    string           `json:"cwd"`
			Replay jsontext.Value   `json:"replayFrom"`
			Key    string           `json:"idempotencyKey"`
			Prompt []jsontext.Value `json:"prompt"`
		}
		if msg.Params != nil && json.Unmarshal(msg.Params, &p) != nil {
			if !fail(-32602) {
				return 1
			}
			continue
		}
		switch msg.Method {
		case "session/new":
			if workspace != "" || p.Cwd == "" {
				if !fail(-32602) {
					return 1
				}
				continue
			}
			workspace = p.Cwd
			active = true
			if !respond(object{"sessionId": session}) {
				return 1
			}
		case "session/list":
			var sessions []object
			if workspace != "" && (p.Cwd == "" || p.Cwd == workspace) {
				sessions = append(sessions, object{"sessionId": session, "cwd": workspace})
			}
			if !respond(object{"sessions": sessions}) {
				return 1
			}
		case "session/resume":
			if p.ID != session || workspace == "" || p.Cwd != workspace {
				if !fail(-32002) {
					return 1
				}
				continue
			}
			if p.Replay.Kind() == '{' {
				var from struct {
					Type string `json:"type"`
				}
				if json.Unmarshal(p.Replay, &from) != nil || from.Type != "start" {
					if !fail(-32602) {
						return 1
					}
					continue
				}
				for _, row := range history {
					if !send(frame{Method: "session/update", Params: row}) {
						return 1
					}
				}
				if !update(object{"sessionUpdate": "replay_complete"}, false) {
					return 1
				}
			}
			phase := "idle"
			if permission != "" {
				phase = "requires_action"
			}
			active = true
			if !state(phase, "") || !respond(object{}) {
				return 1
			}
		case "session/close":
			if p.ID != session {
				if !fail(-32002) {
					return 1
				}
				continue
			}
			active = false
			if !stop() || !respond(object{}) {
				return 1
			}
		case "session/prompt":
			if !active || p.ID != session || len(p.Prompt) == 0 {
				if !fail(-32602) {
					return 1
				}
				continue
			}
			if id := seen[p.Key]; id != "" {
				if !respond(object{"messageId": id}) {
					return 1
				}
				continue
			}
			if permission != "" || used+len(b) > 4<<20 || count >= 256 {
				if !fail(-32603) {
					return 1
				}
				continue
			}
			used += len(b)
			count++
			user := fmt.Sprintf("u-%d", count)
			reply = fmt.Sprintf("a-%d", count)
			tool = fmt.Sprintf("t-%d", count)
			permission = fmt.Sprintf("p-%d", count)
			if p.Key != "" {
				seen[p.Key] = user
			}
			echo := object{"sessionUpdate": "user_message", "messageId": user, "content": p.Prompt}
			if count%2 == 1 && !update(echo, true) {
				return 1
			}
			if !respond(object{"messageId": user}) {
				return 1
			}
			if count%2 == 0 && !update(echo, true) {
				return 1
			}
			if !state("running", "") || !update(object{"sessionUpdate": "tool_call_update", "toolCallId": tool, "title": "Read built-in sample", "kind": "read", "status": "pending"}, true) {
				return 1
			}
			options := []object{{"optionId": "yes", "kind": "allow_once", "name": "Allow once"}, {"optionId": "no", "kind": "reject_once", "name": "Deny"}}
			if !state("requires_action", "") || !send(frame{ID: encode(permission), Method: "session/request_permission", Params: encode(object{"sessionId": session, "title": "Read the built-in sample", "options": options})}) {
				return 1
			}
		case "session/cancel":
			if p.ID == session && !stop() {
				return 1
			}
		case "":
			if permission == "" || string(msg.ID) != string(encode(permission)) {
				continue
			}
			permission = ""
			var result struct {
				Outcome struct {
					Kind string `json:"outcome"`
					ID   string `json:"optionId"`
				} `json:"outcome"`
			}
			status, text := "failed", "Access declined."
			if json.Unmarshal(msg.Result, &result) == nil && result.Outcome.Kind == "selected" && result.Outcome.ID == "yes" {
				status, text = "completed", "The built-in sample is available."
			}
			if !state("running", "") || !update(object{"sessionUpdate": "tool_call_update", "toolCallId": tool, "status": status}, true) {
				return 1
			}
			for _, part := range []string{text, " No project files were accessed."} {
				if !update(object{"sessionUpdate": "agent_message_chunk", "messageId": reply, "content": object{"type": "text", "text": part}}, true) {
					return 1
				}
			}
			if !state("idle", "end_turn") {
				return 1
			}
		default:
			if !fail(-32601) {
				return 1
			}
		}
	}
}
