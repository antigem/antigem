package acp

import (
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"testing"
	"time"

	"gemini-server/pkg/acp/internal/contract"
)

func TestDisplayRulesStayLocalAndExpire(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l := host(t)
		l.a.Actor = localActor
		l.clock.Store(time.Now().UnixMilli())
		v := workSession(t, l, "compat", pref, false)
		q := localRequest{Viewer: v, Dialect: int(pref)}
		view, e := l.m.compatibilityOperation(q, "compatibility")
		if e != nil || len(view.Mappings) != 2 || view.Review == "" || view.Dialect != int(pref) {
			t.Fatal(view, e)
		}
		q.Display = view.Mappings[0].displayRule
		q.Review = view.Review
		change := func(want error) compatibilityView {
			out, e := l.m.compatibilityOperation(q, "display_enable")
			if !errors.Is(e, want) {
				t.Fatal(e, want)
			}
			return out
		}
		change(ErrDenied)
		q.Trust = true
		q.Display.Method = "session/prompt"
		change(ErrDenied)
		q.Display = view.Mappings[0].displayRule
		q.Dialect = 3
		change(ErrDenied)
		q.Dialect = int(pref)
		view = change(nil)
		change(ErrStale)
		l.m.mu.Lock()
		c := l.m.jobs[v.Chat].process.conn
		l.m.mu.Unlock()
		before := c.Snapshot()
		send := func(method, params string) {
			if e := c.receive(encode(frame{RPC: "2.0", Method: method, Params: jsontext.Value(params)})); e != nil {
				t.Fatal(e)
			}
		}
		send("_lab/progress", `{"sessionId":"wrong","percent":70}`)
		send("_lab/progress", `{"sessionId":"compat","percent":150}`)
		send("_lab/progress", `{"sessionId":"compat","percent":"cat /private"}`)
		send("_lab/progress", `{"sessionId":"compat","percent":4,"run":"hidden"}`)
		send("_lab/running", `{"sessionId":"compat","active":true}`)
		view, e = l.m.compatibilityOperation(q, "compatibility")
		if e != nil || view.Mappings[0].Last != "" || view.Mappings[1].Last != "" {
			t.Fatal(view, e)
		}
		send("_lab/progress", `{"sessionId":"compat","percent":53}`)
		view, e = l.m.compatibilityOperation(q, "compatibility")
		if e != nil || view.Mappings[0].Last != "53%" || c.Snapshot().Cursor != before.Cursor {
			t.Fatal(view, e)
		}
		q.Display = view.Mappings[1].displayRule
		q.Review = view.Review
		view = change(nil)
		q.Display = view.Mappings[0].displayRule
		view, e = l.m.compatibilityOperation(q, "display_disable")
		if e != nil || view.Mappings[0].Enabled || view.Mappings[0].Last != "" || !view.Mappings[1].Enabled {
			t.Fatal(view, e)
		}
		c.mu.Lock()
		view = c.compatibilityView([]string{"--model=private", "--secret=private", "--", "--debug"}, time.Now().Add(time.Hour))
		c.mu.Unlock()
		if view.Mappings[1].Enabled || len(view.Flags) != 1 || view.UnknownFlags != 1 || bytes.Contains(encode(view), []byte("private")) {
			t.Fatal(view)
		}
		q.Viewer.Lease = "changed"
		change(ErrDenied)
	}
}

func TestFutureExtensionsAreInert(t *testing.T) {
	for _, rules := range []string{
		`[{"method":"session/update","field":"active","version":1}]`,
		`[{"method":"_a/b","field":"active","version":2}]`,
		`[{"method":"_a/b","field":"token","version":1}]`,
		`[{"method":"_a/b","field":"percent","version":1,"exec":"run"}]`,
		`[{"method":"_a/b","field":"active","version":1},{"method":"_a/b","field":"percent","version":1}]`,
	} {
		var book compatibilityBook
		book.initialize(Peer{Version: 1, Capabilities: jsontext.Value(`{"_meta":{"ai.antigem/display":` + rules + `}}`)})
		if len(book.rules) > 0 {
			t.Fatalf("accepted %s", rules)
		}
	}
	for _, v := range []int{1, 2} {
		f := setup(t, DefaultLimits())
		f.init(v)
		f.write(`{"jsonrpc":"2.0","id":4,"method":"_lab/run","params":{"exec":"secret"}}`)
		f.failCode(-32601)
		cursor := f.c.Snapshot().Cursor
		f.write(`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s","update":{"sessionUpdate":"_future","value":9007199254740993}}}`)
		event := f.event(cursor, "notification")
		if !bytes.Contains(event.Params, []byte("9007199254740993")) {
			t.Fatal("opaque field lost")
		}
		f.write(`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s","update":{"sessionUpdate":"tool_call_update","toolCallId":"x","title":"demo","status":"future","rawInput":{"private":"canary"}}}}`)
		f.event(event.Cursor, "notification")
		f.c.mu.Lock()
		view := f.c.compatibilityView(nil, time.Now())
		f.c.mu.Unlock()
		if view.UnknownUpdates != 1 || view.Opaque != 1 || bytes.Contains(encode(view), []byte("canary")) {
			t.Fatal(view)
		}
		for _, method := range []string{"_lab/run", "session/rewind", "providers/set", "mcp/message", "proxy/initialize"} {
			if e := (<-f.ask(f.ctx, method)).err; !errors.Is(e, ErrDenied) {
				t.Fatal(method, e)
			}
		}
	}
}

func TestMandatoryExtensionAndVersionRollback(t *testing.T) {
	l := host(t)
	for _, extra := range []string{`"requiredExtensions":["_vendor/feature"]`, `"transport":"proxy"`, `"template":{"requiredExtensions":["session/rewind"]}`, `"protocol":{"preferred":1,"allowed":[1],"requiredExtensions":["_old/retired"]}`} {
		q := ProfileInput{ID: "test", Revision: 1, Project: l.a.Workspace, Document: jsontext.Value(`{"formatVersion":1,"label":"test","program":"/bin/test",` + extra + `}`)}
		report, launch, e := resolveProfile(profileHost{OS: "linux"}, q)
		if e != nil || len(report.Issues) == 0 || report.Fingerprint != "" || launch.Program != "" {
			t.Fatal(extra, report, e)
		}
	}
	_, e := decodeHello(PreferPreview, jsontext.Value(`{"protocolVersion":3,"info":{"name":"next","version":"3"}}`))
	if !errors.Is(e, ErrVersion) {
		t.Fatal(e)
	}
	v := l.start()
	t.Setenv("ANTIGEM_ACP_DISABLE_PREVIEW", "1")
	l.spec.Preference = PreviewOnly
	if _, e := prepare(l.spec); !errors.Is(e, ErrVersion) {
		t.Fatal(e)
	}
	l.spec.Preference = Stable
	if _, e := prepare(l.spec); e != nil {
		t.Fatal(e)
	}
	if _, e := l.m.accountOwner(v, l.a.Actor); e != nil {
		t.Fatal(e)
	}
}

func TestAdvertisedOperationRefusedAndOptionRetired(t *testing.T) {
	f := setup(t, DefaultLimits())
	f.init(2)
	pending := f.ask(f.ctx, "session/list")
	req := f.read()
	f.write(`{"jsonrpc":"2.0","id":` + string(req.ID) + `,"error":{"code":-32601,"message":"canary"}}`)
	if (<-pending).err == nil {
		t.Fatal("missing fault")
	}
	f.c.mu.Lock()
	defer f.c.mu.Unlock()
	f.c.controls.replace([]Setting{{ID: "old", Type: "retired"}}, true)
	if v := f.c.compatibilityView(nil, time.Now()); v.Unsupported != 1 || len(v.Degraded) != 1 || v.Degraded[0] != "session/list" || v.UnknownOptions != 1 || bytes.Contains(encode(v), []byte("canary")) {
		t.Fatal(v)
	}
	f.c.controls.replace(nil, false)
	if v := f.c.compatibilityView(nil, time.Now()); v.Missing != 1 || v.UnknownOptions != 0 || v.Unsupported != 1 {
		t.Fatal(v)
	}
}

func TestDraftSurfacesDoNotGrantAuthority(t *testing.T) {
	// The unstable fixtures do not participate in production code generation.
	// Replay every method from both directions including proxy methods.
	for _, v := range []int{1, 2} {
		f := setup(t, DefaultLimits())
		f.init(v)
		read := func(suffix string) map[string]map[string]string {
			data, e := os.ReadFile(fmt.Sprintf("../../../scripts/acp/spec/v%d/meta%s.json", v, suffix))
			if e != nil {
				t.Fatal(e)
			}
			var meta map[string]jsontext.Value
			if e = json.Unmarshal(data, &meta); e != nil {
				t.Fatal(e)
			}
			result := map[string]map[string]string{}
			for side, raw := range meta {
				if side == "version" {
					continue
				}
				var methods map[string]string
				if json.Unmarshal(raw, &methods) != nil {
					t.Fatal(side)
				}
				result[side] = methods
			}
			return result
		}
		stable := read("")
		for side, table := range read(".unstable") {
			for key, method := range table {
				if stable[side][key] == method {
					continue
				}
				t.Run(fmt.Sprintf("v%d/%s/%s", v, side, method), func(t *testing.T) {
					if _, ok := contract.Lookup(v, method); ok {
						t.Fatal("unexpected promotion")
					}
					if e := (<-f.ask(f.ctx, method)).err; !errors.Is(e, ErrDenied) {
						t.Fatal(method, e)
					}
					f.write(string(encode(frame{RPC: "2.0", ID: encode("untrusted"), Method: method, Params: encode(map[string]string{"sessionId": "s"})})))
					f.failCode(-32601)
				})
			}
		}
		p := Peer{Version: v, Capabilities: jsontext.Value(`{"quota":{},"providers":{},"mcpCapabilities":{"acp":true},"session":{"mcp":{"acp":{}},"fork":{},"rewind":{},"prompt":{"skill":{}}}}`)}
		if mcpAllows(p, "acp") || mcpAllows(p, "proxy") {
			t.Fatal("draft transport")
		}
		if _, e := (&run{}).blocks([]jsontext.Value{jsontext.Value(`{"type":"skill","name":"example"}`)}, promptCapabilities(p)); e == nil {
			t.Fatal("skill sent")
		}
		if v == 2 {
			commands, e := decodeCommands(jsontext.Value(`[{"type":"skill","name":"new","description":"test"}]`), v)
			if e != nil || len(commands) != 0 {
				t.Fatal("draft command", e)
			}
		}
		for _, tag := range []string{"prompt_suggestions_update", "cursor_update", "token_usage", "session_rewound"} {
			if contract.KnownUpdate(v, tag) {
				t.Fatal("unexpected update", tag)
			}
			cursor := f.c.Snapshot().Cursor
			f.write(string(encode(frame{RPC: "2.0", Method: "session/update", Params: encode(map[string]any{"sessionId": "s", "update": map[string]any{"sessionUpdate": tag, "private": "raw"}})})))
			f.event(cursor, "notification")
			if len(f.c.Snapshot().Pending) != 0 {
				t.Fatal("unexpected callback")
			}
		}
	}
}
