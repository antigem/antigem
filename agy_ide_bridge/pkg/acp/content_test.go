package acp

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"image"
	"image/png"
	"math"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func tinyPNG() string {
	var b bytes.Buffer
	if e := png.Encode(&b, image.NewRGBA(image.Rect(0, 0, 2, 2))); e != nil {
		panic(e)
	}
	return base64.StdEncoding.EncodeToString(b.Bytes())
}

func TestPromptBlocksAndAnnotations(t *testing.T) {
	picture := tinyPNG()
	clip := make([]byte, 44)
	copy(clip, "RIFF")
	copy(clip[8:], "WAVE")
	work := t.TempDir()
	file := filepath.Join(work, "notes.txt")
	if os.WriteFile(file, []byte("abc"), 0600) != nil {
		t.Fatal("write")
	}
	ref := (&url.URL{Scheme: "file", Path: file}).String()
	r := run{grant: Authority{Workspace: work}}
	all := PromptCaps{true, true, true}
	type obj = map[string]any
	blocks := []jsontext.Value{
		encode(obj{"type": "text", "text": "hello", "annotations": obj{"priority": 0.75, "audience": []string{"user", "assistant"}, "lastModified": "2025-01-21T09:00:00Z"}}),
		encode(obj{"type": "image", "mimeType": "image/png", "data": picture}),
		encode(obj{"type": "audio", "mimeType": "audio/wav", "data": base64.StdEncoding.EncodeToString(clip)}),
		encode(obj{"type": "resource", "resource": obj{"uri": "urn:antigem:text", "text": "文", "mimeType": "text/plain"}}),
		encode(obj{"type": "resource", "resource": obj{"uri": "urn:antigem:file", "blob": "AQE="}}),
		encode(obj{"type": "resource_link", "uri": ref, "name": "notes", "size": 3}),
		encode(obj{"type": "resource_link", "uri": "https://unreachable.example/doc", "name": "external"}),
	}
	got, e := r.blocks(blocks, all)
	if e != nil || len(got) != len(blocks) || !bytes.Contains(encode(got), []byte("0.75")) {
		t.Fatal("valid blocks", e)
	}
	for _, index := range []int{1, 2, 3, 4} {
		if _, e = r.blocks(blocks[index:index+1], PromptCaps{}); !errors.Is(e, ErrContent) {
			t.Fatal("unadvertised", index, e)
		}
	}
	for _, input := range []any{
		obj{"type": "resource_link", "uri": "file:///missing/file", "name": "file"},
		obj{"type": "resource_link", "uri": "https://user:pass@example.org/file", "name": "file"},
		obj{"type": "resource_link", "uri": ref, "name": "file", "size": 4},
		obj{"type": "resource", "resource": obj{"uri": "urn:antigem:x", "text": "one", "blob": "YQ=="}},
		obj{"type": "image", "data": picture, "mimeType": "image/jpeg"},
		obj{"type": "audio", "data": "AAAA=", "mimeType": "audio/mp3"},
		obj{"type": "image", "data": "AAAA", "mimeType": "image/png"},
		obj{"type": "resource_link", "uri": "javascript:void(0)", "name": "no"},
		obj{"type": "text", "text": "a", "annotations": obj{"priority": 2}},
		obj{"type": "text", "text": "a", "annotations": obj{"audience": []string{"other"}}},
		obj{"type": "text", "text": "a", "annotations": obj{"lastModified": "no"}},
		obj{"type": "future", "text": "hello"},
	} {
		if _, err := r.blocks([]jsontext.Value{encode(input)}, all); err == nil {
			t.Fatal("bad media accepted")
		}
	}
	chunk := encode(obj{"type": "text", "text": strings.Repeat("a", maxBlock)})
	if _, e = r.blocks([]jsontext.Value{chunk, chunk, chunk}, all); !errors.Is(e, ErrCapacity) {
		t.Fatal("budget", e)
	}
	bad := math.Inf(1)
	if (&annotations{Priority: &bad}).valid() {
		t.Fatal("invalid priority")
	}
}

func runMediaPeer() int {
	type obj = map[string]any
	rd := bufio.NewReader(os.Stdin)
	v := 1
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	const id = "rich"
	update := func(u obj) { send(frame{Method: "session/update", Params: encode(obj{"sessionId": id, "update": u})}) }
	for {
		raw, e := readFrame(rd, 4<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(raw, &m) != nil {
			return 1
		}
		reply := func(v any) { send(frame{ID: m.ID, Result: encode(v)}) }
		var p struct {
			Version int          `json:"protocolVersion"`
			Prompt  []promptPart `json:"prompt"`
		}
		if json.Unmarshal(m.Params, &p) != nil {
			return 2
		}
		switch m.Method {
		case "initialize":
			v = p.Version
			if v == 1 {
				reply(obj{"protocolVersion": 1, "agentCapabilities": obj{"promptCapabilities": obj{"image": true, "audio": true, "embeddedContext": true}}})
			} else {
				reply(obj{"protocolVersion": 2, "info": obj{"name": "Rich", "version": "1"}, "capabilities": obj{"session": obj{"prompt": obj{"image": obj{}, "audio": obj{}, "embeddedContext": obj{}}}}})
			}
		case "session/new":
			reply(obj{"sessionId": id})
		case "session/prompt":
			if len(p.Prompt) != 6 || p.Prompt[0].Kind != "text" || p.Prompt[1].Kind != "image" || p.Prompt[2].Kind != "audio" ||
				p.Prompt[3].Resource == nil || p.Prompt[4].Resource == nil || p.Prompt[5].Kind != "resource_link" || p.Prompt[1].Annotations == nil {
				return 3
			}
			if v == 2 {
				reply(obj{"messageId": "echo"})
				update(obj{"sessionUpdate": "state_update", "state": "running", "background": []any{}})
				update(obj{"sessionUpdate": "user_message", "messageId": "echo", "content": p.Prompt})
			}
			update(obj{"sessionUpdate": "agent_thought_chunk", "messageId": "t", "content": obj{"type": "text", "text": "private-thought"}})
			update(obj{"sessionUpdate": "agent_message_chunk", "messageId": "a", "content": obj{"type": "text", "text": "Same "}})
			tag := "tool_call_update"
			if v == 1 {
				tag = "tool_call"
			}
			update(obj{"sessionUpdate": tag, "toolCallId": "file", "title": "Reported edit", "status": "in_progress", "rawInput": obj{"private": "tool-canary"}})
			update(obj{"sessionUpdate": "plan_update", "plan": obj{"planId": "a", "type": "markdown", "content": "Original"}})
			update(obj{"sessionUpdate": "plan_update", "plan": obj{"planId": "a", "type": "markdown", "content": "Replacement"}})
			update(obj{"sessionUpdate": "agent_message_chunk", "messageId": "a", "content": obj{"type": "text", "text": "Same"}})
			update(obj{"sessionUpdate": "agent_message_chunk", "messageId": "a", "content": obj{"type": "image", "mimeType": "image/png", "data": tinyPNG()}})
			if v == 2 {
				update(obj{"sessionUpdate": "tool_call_content_chunk", "toolCallId": "file", "content": obj{"type": "terminal", "terminalId": "term"}})
				update(obj{"sessionUpdate": "terminal_update", "terminalId": "term", "command": "inert"})
				for _, b := range []byte("€") {
					update(obj{"sessionUpdate": "terminal_output_chunk", "terminalId": "term", "data": base64.StdEncoding.EncodeToString([]byte{b})})
				}
			}
			update(obj{"sessionUpdate": "notice", "title": "ephemeral-notice", "severity": "info"})
			update(obj{"sessionUpdate": "usage_update", "used": 20, "size": 100, "cost": obj{"amount": 1.75, "currency": "USD"}})
			update(obj{"sessionUpdate": "tool_call_update", "toolCallId": "file", "status": "completed"})
			update(obj{"sessionUpdate": "_future", "ignored": "safe"})
			if v == 2 {
				update(obj{"sessionUpdate": "state_update", "state": "idle", "background": []any{}, "stopReason": "end_turn"})
			} else {
				reply(obj{"stopReason": "end_turn"})
			}
		default:
			if m.ID != nil {
				send(rpcError(m.ID, -32601))
			}
		}
	}
}
