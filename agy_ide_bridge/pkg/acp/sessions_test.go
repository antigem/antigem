package acp

import (
	"bufio"
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

func runHistoryPeer() int {
	type object = map[string]any
	in := bufio.NewReader(os.Stdin)
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	version := 1
	const native = "saved"
	const child = "child"
	const name = "Last change"
	update := func(id string, data object) {
		send(frame{Method: "session/update", Params: encode(object{"sessionId": id, "update": data})})
	}
	for {
		raw, e := readFrame(in, 1<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(raw, &m) != nil {
			return 1
		}
		var q struct {
			V       int            `json:"protocolVersion"`
			Cursor  *string        `json:"cursor"`
			Session string         `json:"sessionId"`
			Cwd     string         `json:"cwd"`
			Title   string         `json:"title"`
			Replay  jsontext.Value `json:"replayFrom"`
		}
		if m.Method != "" && json.Unmarshal(m.Params, &q) != nil {
			return 2
		}
		reply := func(v any) { send(frame{ID: m.ID, Result: encode(v)}) }
		switch m.Method {
		case "initialize":
			version = q.V
			caps := object{"delete": object{}, "title": object{}, "additionalDirectories": object{}}
			if version == 1 {
				for _, key := range []string{"resume", "close", "list"} {
					caps[key] = object{}
				}
				reply(object{"protocolVersion": 1, "agentCapabilities": object{"loadSession": true, "sessionCapabilities": caps}})
			} else {
				reply(object{"protocolVersion": 2, "info": object{"name": "History", "version": "2"}, "capabilities": object{"session": caps}})
			}
		case "session/list":
			cursor := "next"
			if version == 2 {
				cursor = ""
			}
			if q.Cursor == nil {
				reply(object{"sessions": []object{}, "nextCursor": cursor})
				continue
			}
			if *q.Cursor != cursor {
				return 3
			}
			result := object{"sessions": []object{{"sessionId": native, "cwd": q.Cwd, "title": name}, {"sessionId": "old", "cwd": q.Cwd}}}
			if os.Getenv("LOOP") == "1" {
				result["nextCursor"] = cursor
			}
			reply(result)
		case "session/new":
			update("new", object{"sessionUpdate": "session_info_update", "title": "early"})
			reply(object{"sessionId": "new"})
		case "session/resume", "session/load":
			if q.Session != native {
				send(rpcError(m.ID, -32002))
				continue
			}
			if version == 2 && q.Replay != nil || m.Method == "session/load" {
				if version == 2 {
					update(native, object{"sessionUpdate": "subagent_update", "sessionId": child, "capabilities": object{"cancel": object{}}})
				}
				for _, item := range []struct{ tag, id, content string }{
					{"user_message_chunk", "u", "request"}, {"agent_message_chunk", "a", "history "}, {"agent_message_chunk", "a", "only"},
				} {
					update(native, object{"sessionUpdate": item.tag, "messageId": item.id, "content": object{"type": "text", "text": item.content}})
				}
				send(frame{ID: encode("historic"), Method: "session/request_permission", Params: encode(object{"sessionId": native})})
				b, e := readFrame(in, 1<<20)
				if e != nil || !bytes.Contains(b, []byte("cancelled")) {
					return 4
				}
				if version == 2 {
					update(native, object{"sessionUpdate": "replay_complete"})
					update(native, object{"sessionUpdate": "session_info_update", "title": "current"})
					if os.Getenv("MARKER") != "missing" {
						update(child, object{"sessionUpdate": "replay_complete"})
					}
				}
				if os.Getenv("MARKER") == "truncated" {
					return 0
				}
				if os.Getenv("MARKER") == "error" {
					send(rpcError(m.ID, -32603))
					continue
				}
			}
			if version == 2 {
				update(native, object{"sessionUpdate": "state_update", "state": "idle", "background": []object{}})
			}
			reply(object{})
		case "session/set_title":
			reply(object{"title": q.Title})
		case "session/close", "session/delete":
			reply(object{})
		default:
			if m.ID != nil {
				send(rpcError(m.ID, -32601))
			}
		}
	}
}

func historyHarness(t *testing.T, pref Preference, env map[string]string) (*hostLab, Viewer) {
	t.Helper()
	l := host(t)
	l.a.Purpose = "history"
	l.spec.Args = []string{"--acp-history-peer"}
	l.spec.Preference = pref
	l.spec.Env = env
	v := l.start()
	if _, pending, e := l.m.initialAccount(t.Context(), v, l.a); pending || e != nil {
		t.Fatal(e)
	}
	return l, v
}

func TestSessionHistoryLifecycle(t *testing.T) {
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l, v := historyHarness(t, pref, map[string]string{"LOOP": "1"})
		do := func(op string, q SessionRequest) any {
			t.Helper()
			value, e := l.m.manageSession(t.Context(), "session_"+op, v, l.a.Actor, op+fmt.Sprint(q.Next), q)
			if e != nil {
				t.Fatal(op, e)
			}
			return value
		}
		a := do("list", SessionRequest{}).(sessionPage)
		if len(a.Sessions) != 0 || !a.More {
			t.Fatal("empty lost cursor")
		}
		b := do("list", SessionRequest{Next: true}).(sessionPage)
		if len(b.Sessions) != 2 || !b.Loop || b.More {
			t.Fatal("wrong pagination")
		}
		if _, e := l.m.manageSession(t.Context(), "session_list", v, "local", "extra", SessionRequest{Next: true}); e != ErrCursor {
			t.Fatal("active loop", e)
		}
		if do("rename", SessionRequest{ID: "old", Title: "Renamed"}).(map[string]string)["title"] != "Renamed" {
			t.Fatal("rename")
		}
		do("delete", SessionRequest{ID: "old"})
		result := do("restore", SessionRequest{ID: "saved", Replay: true}).(sessionSetup)
		if result.Warning || !result.Restored || result.Session != "saved" || len(result.Updates) < 3 || result.Cursor.Generation != v.Generation {
			t.Fatal("history", result.Warning)
		}
		if pref == PreviewOnly {
			if result.Updates[len(result.Updates)-1].Replay {
				t.Fatal("live update folded into history")
			}
			if bytes.Contains(result.Updates[0].Update, []byte("cancel")) {
				t.Fatal("child permission carried over")
			}
		}
		snap, e := l.m.Snapshot(v, "local")
		if e != nil || snap.Metrics.Callbacks > 0 || snap.Sessions["child"].CanCancel {
			t.Fatal("historical action escaped")
		}
		if _, e = l.m.manageSession(t.Context(), "session_delete", v, "local", "active-delete", SessionRequest{ID: "saved"}); e != ErrConflict {
			t.Fatal("active deletion", e)
		}
		do("close", SessionRequest{ID: "saved"})
		if e = l.m.submit(v, "local", "msg", "after close"); e == nil {
			t.Fatal("closed session dispatch")
		}
	}
}

func TestReplayBoundaries(t *testing.T) {
	for _, mode := range []string{"missing", "truncated", "error"} {
		l, v := historyHarness(t, PreviewOnly, map[string]string{"MARKER": mode})
		value, e := l.m.manageSession(t.Context(), "session_restore", v, "local", "resume", SessionRequest{ID: "saved", Saved: true, Replay: true})
		if mode == "missing" {
			if e != nil || !value.(sessionSetup).Warning {
				t.Fatal("missing child marker", e)
			}
		} else if !errors.Is(e, ErrReplay) {
			t.Fatal("truncated replay published", mode, e)
		}
		if e = l.m.submit(v, "local", "retry", "should be frozen"); e == nil {
			t.Fatal("ambiguous session accepted work")
		}
	}
	for _, pref := range []Preference{Stable, PreviewOnly} {
		l, v := historyHarness(t, pref, nil)
		value, e := l.m.manageSession(t.Context(), "session_restore", v, "local", "resume", SessionRequest{ID: "saved", Saved: true})
		if e != nil || value.(sessionSetup).Restored {
			t.Fatal("replay was not requested", e)
		}
	}
}

func TestNewSessionReusingAnActiveIDReportsConflict(t *testing.T) {
	l, first := historyHarness(t, Stable, nil)
	if _, err := l.m.openSession(t.Context(), first, l.a.Actor, "session/new", "", false); err != nil {
		t.Fatal(err)
	}
	// The history peer always returns "new", including from another process.
	plan, err := l.m.Review(l.a, "second-chat", l.spec)
	if err != nil {
		t.Fatal(err)
	}
	binding, _, err := l.m.Start(t.Context(), l.a, plan.ID, true)
	if err != nil {
		t.Fatal(err)
	}
	second, err := l.m.Attach(binding, l.a.Actor)
	if err != nil {
		t.Fatal(err)
	}
	if _, pending, err := l.m.initialAccount(t.Context(), second, l.a); err != nil || pending {
		t.Fatal("unexpected account review", err)
	}
	if _, err = l.m.openSession(t.Context(), second, l.a.Actor, "session/new", "", false); !errors.Is(err, errSessionInUse) || !errors.Is(err, ErrConflict) {
		t.Fatal("duplicate session should report a conflict", err)
	}
	if _, err = l.m.sessionInitial(first, l.a.Actor); err != nil {
		t.Fatal("original session should remain available", err)
	}
}

func TestSessionEarlyUpdateAndExclusiveWriter(t *testing.T) {
	l, v := historyHarness(t, Stable, nil)
	other, e := l.m.Attach(v.Binding, "local")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.manageSession(t.Context(), "session_list", other, "local", "query", SessionRequest{}); !errors.Is(e, ErrDenied) {
		t.Fatal("observer became writer", e)
	}
	if _, e = l.m.transfer(other, "local"); !errors.Is(e, ErrDenied) {
		t.Fatal("stole writer")
	}
	res, e := l.m.openSession(t.Context(), v, "local", "session/new", "", false)
	if e != nil || res.Session != "new" || len(res.Updates) != 1 || res.Updates[0].Replay {
		t.Fatal("early notification lost", e)
	}
	if e = l.m.submit(other, "local", "msg", "text"); !errors.Is(e, ErrDenied) {
		t.Fatal("duplicate consumer", e)
	}
	next, e := l.m.transfer(v, "local")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.sessionInitial(v, "local"); !errors.Is(e, ErrStale) {
		t.Fatal("old writer survived")
	}
	if _, e = l.m.sessionInitial(next, "local"); e != nil {
		t.Fatal("missing snapshot")
	}
	if e = l.m.Detach(other, "local"); e != nil {
		t.Fatal(e)
	}
	l.clock.Add(180000)
	if _, e = l.m.sessionInitial(next, "local"); !errors.Is(e, ErrStale) {
		t.Fatal("stale generation")
	}
}

func TestSessionCursorMergeAndChangedRoots(t *testing.T) {
	pages := &sessionPages{seen: map[string]bool{}, known: map[string]SessionInfo{}}
	q := func(dirs []string, cwd string) jsontext.Value {
		return encode(map[string]any{"sessions": []SessionInfo{{ID: "known", Cwd: cwd, Directories: dirs}}})
	}
	if _, e := pages.add(q([]string{"/extra"}, "/a"), "/a", sessionCapabilities{Roots: true}); e != nil {
		t.Fatal(e)
	}
	if _, e := pages.add(q(nil, "/a"), "/a", sessionCapabilities{Roots: true}); e != nil || len(pages.known["known"].Directories) != 0 {
		t.Fatal("stale roots")
	}
	if _, e := pages.add(q(nil, "/b"), "/a", sessionCapabilities{Roots: true}); e == nil {
		t.Fatal("filter lost")
	}
	s := newStage(2, "session/resume", "a", true)
	marker := jsontext.Value(`{"sessionId":"a","update":{"sessionUpdate":"replay_complete"}}`)
	if _, e := s.add(marker); e != nil {
		t.Fatal(e)
	}
	if _, e := s.add(marker); !errors.Is(e, ErrProtocol) {
		t.Fatal("duplicate marker")
	}
	if e := s.finish(encode(struct{}{}), Cursor{}); e != nil || s.setup.Warning {
		t.Fatal("empty replay")
	}
}

func TestRecoveryWindowNeverReissuesAnExpiredTicket(t *testing.T) {
	c := Conn{generation: "connection", limits: DefaultLimits(), log: logbook{signal: make(chan struct{}), retain: true}}
	c.limits.Events = 2
	c.emit(Event{Kind: "request", Method: "session/request_permission", Ticket: "old"})
	c.emit(Event{Kind: "answered", Ticket: "old"})
	c.emit(Event{Kind: "notification"})
	c.emit(Event{Kind: "notification"})
	cursor := Cursor{Generation: c.generation}
	if _, e := c.Next(t.Context(), cursor, 8); !errors.Is(e, ErrGap) {
		t.Fatal("ordinary gap lost")
	}
	items, e := c.recoverPage(cursor)
	if e != nil || len(items) != 4 || items[0].Kind != "expired" || items[0].Ticket != "" || items[3].Seq != 4 {
		t.Fatal("wrong recovery", e)
	}
	if _, e = c.recoverPage(Cursor{Generation: "other"}); !errors.Is(e, ErrStale) {
		t.Fatal("wrong generation")
	}
	for range 4200 {
		c.emit(Event{Kind: "notification"})
	}
	if _, e = c.recoverPage(cursor); !errors.Is(e, ErrGap) {
		t.Fatal("silent missing prefix")
	}
}

func TestReplacedAdditionalRootVoidsRestore(t *testing.T) {
	l := host(t)
	extra := filepath.Join(filepath.Dir(l.spec.Workspace), "extra")
	if os.Mkdir(extra, 0700) != nil {
		t.Fatal("create root")
	}
	l.spec.Settings = &ProfileReport{Roots: []string{extra}, Fingerprint: "scope"}
	l.a.Fingerprint = "scope"
	l.spec.Args = []string{"--acp-history-peer"}
	v := l.start()
	if os.Rename(extra, extra+".old") != nil || os.Mkdir(extra, 0700) != nil {
		t.Fatal("replace root")
	}
	if _, e := l.m.createSession(t.Context(), v, l.a); !errors.Is(e, ErrDenied) {
		t.Fatal("new inode treated as reviewed root", e)
	}
}
