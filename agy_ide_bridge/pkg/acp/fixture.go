package acp

import (
	"bufio"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"io"
)

// Fixture is a deliberately inert agent carried in the bridge for offline
// connection checks. It has no file, terminal, account or network service.
func Fixture(input io.Reader, output io.Writer) int {
	reader := bufio.NewReader(input)
	send := func(f frame) bool {
		f.RPC = "2.0"
		data := encode(f)
		if data == nil {
			return false
		}
		n, e := output.Write(append(data, '\n'))
		return e == nil && n == len(data)+1
	}
	ready, opened := false, false
	var pending jsontext.Value
	const id = "local-example"
	for {
		line, err := readFrame(reader, 1<<20)
		if err == io.EOF {
			return 0
		}
		if err != nil {
			return 1
		}
		var msg frame
		if json.Unmarshal(line, &msg) != nil || msg.RPC != "2.0" {
			return 1
		}
		fail := func(code int) bool { return msg.ID == nil || send(rpcError(msg.ID, code)) }
		switch msg.Method {
		case "initialize":
			var init struct {
				Version int `json:"protocolVersion"`
			}
			if !ready && json.Unmarshal(msg.Params, &init) == nil && init.Version == 2 {
				return previewFixture(reader, send, msg.ID)
			}
			if !send(frame{ID: msg.ID, Result: jsontext.Value(`{"protocolVersion":1,"agentInfo":{"name":"AntiGem example","version":"1"},"agentCapabilities":{}}`)}) {
				return 1
			}
			ready = true
		case "session/new":
			if !ready || opened {
				if !fail(-32600) {
					return 1
				}
				continue
			}
			opened = true
			if !send(frame{ID: msg.ID, Result: encode(map[string]string{"sessionId": id})}) {
				return 1
			}
		case "session/prompt":
			if !opened || pending != nil {
				if !fail(-32600) {
					return 1
				}
				continue
			}
			pending = msg.ID
			if !send(frame{Method: "session/update", Params: jsontext.Value(`{"sessionId":"local-example","update":{"sessionUpdate":"tool_call","toolCallId":"check","kind":"read","title":"Read built-in sample","status":"pending"}}`)}) {
				return 1
			}
			if !send(frame{ID: encode("sample"), Method: "session/request_permission", Params: jsontext.Value(`{"sessionId":"local-example","toolCall":{"toolCallId":"check","title":"Read the built-in sample","kind":"read"},"options":[{"optionId":"yes","kind":"allow_once","name":"Allow once"},{"optionId":"no","kind":"reject_once","name":"Deny"}]}`)}) {
				return 1
			}
		case "session/cancel":
			if pending != nil {
				if !send(frame{ID: pending, Result: jsontext.Value(`{"stopReason":"cancelled"}`)}) {
					return 1
				}
				pending = nil
			}
		case "":
			if pending == nil || string(msg.ID) != `"sample"` {
				continue
			}
			var answer struct {
				Outcome struct {
					Kind   string `json:"outcome"`
					Option string `json:"optionId"`
				} `json:"outcome"`
			}
			text := "Access declined."
			status := "failed"
			if json.Unmarshal(msg.Result, &answer) == nil && answer.Outcome.Kind == "selected" && answer.Outcome.Option == "yes" {
				text = "The built-in sample is available."
				status = "completed"
			}
			if !send(frame{Method: "session/update", Params: encode(map[string]any{"sessionId": id, "update": map[string]string{"sessionUpdate": "tool_call_update", "toolCallId": "check", "status": status}})}) {
				return 1
			}
			for _, part := range []string{text, " No project files were accessed."} {
				if !send(frame{Method: "session/update", Params: encode(map[string]any{"sessionId": id, "update": map[string]any{"sessionUpdate": "agent_message_chunk", "content": map[string]string{"type": "text", "text": part}}})}) {
					return 1
				}
			}
			if !send(frame{ID: pending, Result: jsontext.Value(`{"stopReason":"end_turn"}`)}) {
				return 1
			}
			pending = nil
		default:
			if !fail(-32601) {
				return 1
			}
		}
	}
}
