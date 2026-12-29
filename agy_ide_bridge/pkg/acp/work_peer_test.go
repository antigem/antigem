package acp

import (
	"bufio"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"os"
	"strings"
	"time"
)

func runWorkPeer() int {
	type o = map[string]any
	in := bufio.NewReader(os.Stdin)
	id := os.Getenv("WORKER_ID")
	if id == "" {
		id = "main"
	}
	var version, turn int
	var cwd string
	var prompt jsontext.Value
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	update := func(session string, u o) {
		send(frame{Method: "session/update", Params: encode(o{"sessionId": session, "update": u})})
	}
	body := func(text string) o { return o{"type": "text", "text": text} }
	agent := func(session, key, text string) {
		update(session, o{"sessionUpdate": "agent_message_chunk", "messageId": key, "content": body(text)})
	}
	child := func(parent, child, title, state string) {
		update(parent, o{"sessionUpdate": "subagent_update", "sessionId": child, "title": title, "description": "Assigned by agent", "state": o{"state": state}, "capabilities": o{"cancel": o{}}})
	}
	finish := func(reason string, bg []o) {
		if version == 1 {
			send(frame{ID: prompt, Result: encode(o{"stopReason": reason})})
			prompt = nil
		} else {
			update(id, o{"sessionUpdate": "state_update", "state": "idle", "stopReason": reason, "background": bg})
		}
	}
	for {
		line, e := readFrame(in, 2<<20)
		if e != nil {
			return 0
		}
		var msg frame
		if json.Unmarshal(line, &msg) != nil {
			return 1
		}
		var p struct {
			Version int              `json:"protocolVersion"`
			Session string           `json:"sessionId"`
			Cwd     string           `json:"cwd"`
			Prompt  []jsontext.Value `json:"prompt"`
			Tool    string           `json:"toolCallId"`
		}
		if msg.Params != nil && json.Unmarshal(msg.Params, &p) != nil {
			return 2
		}
		respond := func(result o) { send(frame{ID: msg.ID, Result: encode(result)}) }
		switch msg.Method {
		case "initialize":
			version = p.Version
			if id == "compat" {
				caps := o{"session": o{}, "_meta": o{"ai.antigem/display": []o{
					{"method": "_lab/progress", "field": "percent", "version": 1},
					{"method": "_lab/running", "field": "active", "version": 1},
				}}}
				if version == 1 {
					respond(o{"protocolVersion": 1, "agentCapabilities": caps})
				} else {
					respond(o{"protocolVersion": 2, "info": o{"name": "work", "version": "1"}, "capabilities": caps})
				}
				continue
			}
			if version == 1 {
				respond(o{"protocolVersion": 1})
			} else {
				respond(o{"protocolVersion": 2, "info": o{"name": "work", "version": "1"}, "capabilities": o{"session": o{}}})
			}
		case "session/new", "session/resume":
			cwd = p.Cwd
			respond(o{"sessionId": id})
		case "session/prompt":
			prompt = msg.ID
			turn++
			if len(p.Prompt) == 0 {
				return 3
			}
			task := reportText(p.Prompt[0])
			if id == "compat" {
				send(frame{Method: "_lab/progress", Params: encode(o{"sessionId": id, "percent": 42})})
				send(frame{Method: "_lab/running", Params: encode(o{"sessionId": id, "active": true})})
				send(frame{Method: "_unknown/private", Params: encode(o{"sessionId": id, "secret": "compat-canary"})})
			}
			if version == 2 {
				key := fmt.Sprintf("turn-%d", turn)
				respond(o{"messageId": key})
				update(id, o{"sessionUpdate": "state_update", "state": "running", "background": []o{}})
				update(id, o{"sessionUpdate": "user_message", "messageId": key, "content": p.Prompt})
			}
			if strings.HasPrefix(task, "branches") {
				child(id, "research", "Research", "running")
				child("research", "nested", "Check", "running")
				update(id, o{"sessionUpdate": "session_message", "messageId": "out", "senderSessionId": id, "recipientSessionId": "research", "recipientMessageId": "in", "content": []o{body("investigate")}})
				update("research", o{"sessionUpdate": "session_message", "messageId": "in", "senderSessionId": id, "recipientSessionId": "research", "senderMessageId": "out", "content": []o{body("investigate")}})
				agent("research", "inner", "branch text")
				update("research", o{"sessionUpdate": "agent_thought_chunk", "messageId": "secret", "content": body("private-only")})
				update("research", o{"sessionUpdate": "tool_call_update", "toolCallId": "check", "title": "Project scan", "status": "in_progress"})
				update("research", o{"sessionUpdate": "usage_update", "used": 20, "size": 500})
				agent(id, "outer", "Parent answer")
				finish("end_turn", []o{{"type": "session", "sessionId": "research"}})
				continue
			}
			if strings.HasPrefix(task, "hold") {
				continue
			}
			if strings.HasPrefix(task, "ask") {
				params := o{"sessionId": id, "title": "Worker question", "options": []o{{"optionId": "ok", "name": "OK", "kind": "allow_once"}}}
				if version == 1 {
					params["toolCall"] = o{"toolCallId": "ask", "title": "Worker question"}
				} else {
					update(id, o{"sessionUpdate": "state_update", "state": "requires_action", "background": []o{}})
					params["subject"] = o{"type": "command", "command": "echo hello", "cwd": cwd}
				}
				send(frame{ID: encode("permission"), Method: "session/request_permission", Params: encode(params)})
				continue
			}
			if strings.HasPrefix(task, "empty") {
				finish("end_turn", []o{})
				continue
			}
			if strings.HasPrefix(task, "slow") {
				time.Sleep(250 * time.Millisecond)
			}
			update(id, o{"sessionUpdate": "agent_thought_chunk", "messageId": "secret", "content": body("private-only")})
			agent(id, "step", "Progress")
			update(id, o{"sessionUpdate": "tool_call_update", "toolCallId": "test", "status": "completed", "title": "Worker test", "rawInput": o{"data": "raw-only"}, "rawOutput": o{"data": "sensitive-only"}})
			visible := "Public result " + id + " api_key=hidden-value"
			if strings.HasPrefix(task, "public") || strings.HasPrefix(task, "Reviewed conversation excerpts") {
				visible = "Public answer by " + id
			}
			if strings.HasPrefix(task, "large") {
				visible = strings.Repeat("💡", 20000)
			}
			agent(id, "answer", visible)
			if version == 2 && strings.HasPrefix(task, "background") {
				update(id, o{"sessionUpdate": "tool_call_update", "toolCallId": "delay", "status": "paused", "capabilities": o{"cancel": o{}}})
				finish("end_turn", []o{{"type": "tool_call", "toolCallId": "delay"}})
				continue
			}
			finish("end_turn", []o{})
			if strings.HasPrefix(task, "follow") {
				if version == 2 {
					update(id, o{"sessionUpdate": "state_update", "state": "running"})
				}
				agent(id, "later", "autonomous follow-up")
				if version == 2 {
					finish("end_turn", []o{})
				}
			}
		case "session/cancel":
			if p.Session == id {
				finish("cancelled", []o{})
			} else {
				if version == 2 {
					update(p.Session, o{"sessionUpdate": "state_update", "state": "idle", "stopReason": "cancelled", "background": []o{}})
				}
				parent := id
				if p.Session == "nested" {
					parent = "research"
				}
				update(parent, o{"sessionUpdate": "subagent_update", "sessionId": p.Session, "state": o{"state": "idle", "stopReason": "cancelled"}})
			}
		case "tool_call/cancel":
			respond(o{})
			update(id, o{"sessionUpdate": "tool_call_update", "toolCallId": p.Tool, "status": "cancelled"})
			finish("end_turn", []o{})
		case "":
			if string(msg.ID) == `"permission"` {
				agent(id, "answer", "After decision")
				finish("end_turn", []o{})
			}
		}
	}
}
