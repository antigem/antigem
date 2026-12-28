// Package acp runs the app's private client connection. The host owns the
// program, workspace, grants and transport. No public RPC forwarder is exposed.
package acp

import (
	"bufio"
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"io"
	"strconv"
	"strings"
)

const ContractVersion = 1

var (
	ErrClosed   = errors.New("ACP connection closed")
	ErrProtocol = errors.New("invalid ACP protocol")
	ErrVersion  = errors.New("unsupported ACP version")
	ErrCapacity = errors.New("ACP limit reached")
	ErrStale    = errors.New("expired ACP reference")
	ErrGap      = errors.New("ACP event history unavailable")
	ErrDenied   = errors.New("ACP operation unavailable")
	ErrFraming  = errors.New("invalid ACP framing")
	ErrWrite    = errors.New("ACP write interrupted")
)

// Fault retains agent-supplied detail only for an explicitly authorized caller.
// Error intentionally never includes untrusted message or data.
type Fault struct {
	Code    int            `json:"code"`
	Message string         `json:"message"`
	Data    jsontext.Value `json:"data,omitzero"`
}

func (e *Fault) Error() string { return fmt.Sprintf("ACP error %d", e.Code) }

// A write that started may have reached the agent, even if its reply was lost.
type Unconfirmed struct{ Cause error }

func (e *Unconfirmed) Error() string { return "ACP delivery unknown" }
func (e *Unconfirmed) Unwrap() error { return e.Cause }

type frame struct {
	RPC    string         `json:"jsonrpc"`
	ID     jsontext.Value `json:"id,omitzero"`
	Method string         `json:"method,omitzero"`
	Params jsontext.Value `json:"params,omitzero"`
	Result jsontext.Value `json:"result,omitzero"`
	Error  jsontext.Value `json:"error,omitzero"`
}

func encode(v any) jsontext.Value {
	b, err := json.Marshal(v)
	if err != nil {
		return nil
	}
	return b
}

func readFrame(in *bufio.Reader, limit int) ([]byte, error) {
	var line []byte
	for {
		// ReadSlice waits for either a delimiter or a full buffer. When the
		// remaining allowance is smaller, stop on the first excess byte,
		// even if the peer never writes the newline or closes its pipe.
		if limit-len(line) < in.Size() {
			for {
				b, err := in.ReadByte()
				if err != nil {
					if len(line) != 0 {
						return nil, ErrFraming
					}
					return nil, err
				}
				if b == '\n' {
					return bytes.TrimSuffix(line, []byte{'\r'}), nil
				}
				if len(line) == limit {
					return nil, ErrCapacity
				}
				line = append(line, b)
			}
		}
		part, err := in.ReadSlice('\n')
		if err == nil {
			part = part[:len(part)-1]
			if len(line) > 0 {
				part = append(line, part...)
			}
			return bytes.TrimSuffix(part, []byte{'\r'}), nil
		}
		if err == bufio.ErrBufferFull {
			line = append(line, part...)
			continue
		}
		if len(line) > 0 || len(part) > 0 {
			return nil, ErrFraming
		}
		return nil, err
	}
}

// Bound nesting before decoding. Reject duplicate keys, invalid UTF-8 and
// concatenated values even inside unrecognized extensions.
func validJSON(b []byte) bool {
	d := jsontext.NewDecoder(bytes.NewReader(b))
	for {
		if _, err := d.ReadToken(); err != nil || d.StackDepth() > 64 {
			return false
		}
		if d.StackDepth() == 0 {
			return d.PeekKind() == 0 && jsontext.Value(b).IsValid()
		}
	}
}

func keyOf(id jsontext.Value, version int) (string, bool) {
	switch id.Kind() {
	case '"':
		var s string
		if len(id) > 2048 || json.Unmarshal(id, &s) != nil {
			return "", false
		}
		return "s" + s, true
	case '0':
		n, err := strconv.ParseInt(string(id), 10, 64)
		if err != nil || version == 2 && (n < -9007199254740991 || n > 9007199254740991) {
			return "", false
		}
		return "i" + strconv.FormatInt(n, 10), true
	}
	return "", false
}

func rpcError(id jsontext.Value, code int) frame {
	if len(id) == 0 {
		id = encode(nil)
	}
	msg := map[int]string{-32700: "Parse error", -32600: "Invalid request", -32601: "Method not found", -32602: "Invalid params", -32603: "Internal error", -32800: "Request cancelled"}[code]
	return frame{ID: id, Error: encode(Fault{Code: code, Message: msg})}
}

type Preference uint8

const (
	Stable Preference = iota + 1
	PreviewOnly
	PreferPreview
)

// ClientFeatures are explicit host commitments, never inferred from an agent.
type ClientFeatures struct {
	FilesRead, FilesWrite, Terminal, TerminalLogin, Forms, URLs, Plans, Children, BooleanOptions, Notices, Compaction bool
}

func (features ClientFeatures) advertised(v int) map[string]any {
	caps := map[string]any{}
	marker := struct{}{}
	if features.TerminalLogin {
		if v == 1 {
			caps["auth"] = map[string]bool{"terminal": true}
		} else {
			caps["auth"] = map[string]any{"terminal": marker}
		}
	}
	elicitation := map[string]any{}
	if features.Forms {
		elicitation["form"] = marker
	}
	if features.URLs {
		elicitation["url"] = marker
	}
	if len(elicitation) > 0 {
		caps["elicitation"] = elicitation
	}
	if v == 1 {
		if features.FilesRead || features.FilesWrite {
			caps["fs"] = map[string]bool{"readTextFile": features.FilesRead, "writeTextFile": features.FilesWrite}
		}
		if features.Terminal {
			caps["terminal"] = true
		}
		if features.Plans {
			caps["plan"] = marker
		}
		if features.Children {
			caps["subagents"] = marker
		}
		session := map[string]any{}
		if features.BooleanOptions {
			session["configOptions"] = map[string]any{"boolean": marker}
		}
		if features.Notices {
			session["notices"] = marker
		}
		if features.Compaction {
			session["compaction"] = marker
		}
		if len(session) > 0 {
			caps["session"] = session
		}
	}
	return caps
}

func (f ClientFeatures) allows(method string, params jsontext.Value) bool {
	switch method {
	case "session/request_permission", "session/update", "auth/status_update":
		return true
	case "elicitation/complete":
		return f.URLs
	case "elicitation/create":
		var x struct {
			Mode string `json:"mode"`
		}
		return json.Unmarshal(params, &x) == nil && (f.Forms && x.Mode == "form" || f.URLs && x.Mode == "url")
	case "fs/read_text_file":
		return f.FilesRead
	case "fs/write_text_file":
		return f.FilesWrite
	default:
		return strings.HasPrefix(method, "terminal/") && f.Terminal
	}
}

// Peer represents one completed handshake. Capabilities are private to the
// connection and only true v1 flags or explicit object markers enable access.
type Peer struct {
	Version       int
	Name, Release string
	Capabilities  jsontext.Value
	AuthMethods   jsontext.Value
}

func (p Peer) Supports(path string) bool {
	data := p.Capabilities
	for _, key := range strings.Split(path, ".") {
		var children map[string]jsontext.Value
		if json.Unmarshal(data, &children) != nil {
			return false
		}
		data = children[key]
	}
	if p.Version == 1 {
		switch path {
		case "loadSession", "promptCapabilities.image", "promptCapabilities.audio", "promptCapabilities.embeddedContext", "mcpCapabilities.http", "mcpCapabilities.sse":
			return string(data) == "true"
		}
	}
	return data.Kind() == '{'
}

// permits checks only connection-level prerequisites. The session owner
// checks item-specific controls such as a tool's current cancel marker.
func (p Peer) permits(method string) bool {
	switch method {
	case "auth/status":
		return p.Supports("auth.status")
	case "logout":
		return p.Supports("auth.logout")
	case "auth/login", "auth/logout", "authenticate":
		var methods []jsontext.Value
		return json.Unmarshal(p.AuthMethods, &methods) == nil && len(methods) > 0
	}
	prefix := "sessionCapabilities."
	if p.Version == 2 {
		if !p.Supports("session") {
			return false
		}
		prefix = "session."
	}
	switch method {
	case "session/load":
		return p.Version == 1 && p.Supports("loadSession")
	case "session/list", "session/close", "session/resume":
		return p.Version == 2 || p.Supports(prefix+strings.TrimPrefix(method, "session/"))
	case "session/delete", "session/options":
		return p.Supports(prefix + strings.TrimPrefix(method, "session/"))
	case "session/set_title":
		return p.Supports(prefix + "title")
	default:
		return true
	}
}

func initialize(pref Preference, features ClientFeatures, version string) (jsontext.Value, error) {
	info := map[string]string{"name": "AntiGem", "version": version}
	switch pref {
	case Stable:
		return encode(map[string]any{"protocolVersion": 1, "clientInfo": info, "clientCapabilities": features.advertised(1)}), nil
	case PreferPreview, PreviewOnly:
		return encode(map[string]any{"protocolVersion": 2, "info": info, "capabilities": features.advertised(2)}), nil
	default:
		return nil, ErrVersion
	}
}

func decodeHello(pref Preference, raw jsontext.Value) (Peer, error) {
	var result struct {
		V     int            `json:"protocolVersion"`
		V1    jsontext.Value `json:"agentInfo"`
		V2    jsontext.Value `json:"info"`
		Caps1 jsontext.Value `json:"agentCapabilities"`
		Caps2 jsontext.Value `json:"capabilities"`
		Auth  jsontext.Value `json:"authMethods"`
	}
	if json.Unmarshal(raw, &result) != nil {
		return Peer{}, ErrProtocol
	}
	info, caps := result.V1, result.Caps1
	switch {
	case result.V == 1 && pref != PreviewOnly:
	case result.V == 2 && pref != Stable:
		info, caps = result.V2, result.Caps2
		if info.Kind() != '{' {
			return Peer{}, ErrProtocol
		}
	default:
		return Peer{}, ErrVersion
	}
	var desc struct {
		Name    string `json:"name"`
		Version string `json:"version"`
	}
	if info.Kind() == '{' {
		if json.Unmarshal(info, &desc) != nil || desc.Name == "" || desc.Version == "" {
			return Peer{}, ErrProtocol
		}
	} else if len(info) > 0 && info.Kind() != 'n' {
		return Peer{}, ErrProtocol
	}
	if len(caps) > 0 && caps.Kind() != '{' && caps.Kind() != 'n' {
		return Peer{}, ErrProtocol
	}
	if len(result.Auth) > 0 && result.Auth.Kind() != '[' && result.Auth.Kind() != 'n' {
		return Peer{}, ErrProtocol
	}
	return Peer{Version: result.V, Name: desc.Name, Release: desc.Version, Capabilities: caps, AuthMethods: result.Auth}, nil
}

// Stream closes must unblock pending reads and writes, including on shutdown.
type Streams struct {
	Input       io.WriteCloser
	Output      io.ReadCloser
	Diagnostics io.ReadCloser
}
