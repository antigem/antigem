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
	"strings"
	"sync"
	"testing"
)

func textOwner(t *testing.T) (workspaceRoot, fileStore, string) {
	t.Helper()
	home, e := filepath.EvalSymlinks(t.TempDir())
	if e != nil {
		t.Fatal(e)
	}
	work := filepath.Join(home, "dev")
	if e = os.Mkdir(work, 0700); e != nil {
		t.Fatal(e)
	}
	info, e := os.Stat(work)
	if e != nil {
		t.Fatal(e)
	}
	return workspaceRoot{work, info}, fileStore{base: filepath.Join(home, "backups")}, filepath.Join(work, "note.txt")
}
func textProposal(t *testing.T, root workspaceRoot, name, value string) *fileProposal {
	t.Helper()
	p, e := reviewFile(root, textRequest{Path: name, Content: &value}, EditorRevision{Source: "disk"})
	if e != nil {
		t.Fatal(e)
	}
	return p
}
func TestReadTextRangesAndEditor(t *testing.T) {
	for _, tc := range []struct {
		data         string
		start, limit uint32
		want         string
	}{
		{"", 1, 8, ""}, {"one\ntwo\nthree", 1, 1, "one\n"}, {"one\ntwo\nthree", 3, 1, "three"},
		{"α\r\nβ\r\n", 2, 5, "β\r\n"}, {"a\rb\r", 1, 2, "a\rb\r"}, {"a\n", 5, 7, ""}, {"a\n", 1, 0, ""},
	} {
		out, e := textRange(tc.data, &tc.start, &tc.limit)
		if e != nil || out != tc.want {
			t.Fatalf("line %d got %q, %v", tc.start, out, e)
		}
	}
	var zero uint32
	if _, e := textRange("a", &zero, nil); e == nil {
		t.Fatal("zero line")
	}
	root, _, target := textOwner(t)
	if e := os.WriteFile(target, []byte("disk"), 0640); e != nil {
		t.Fatal(e)
	}
	edited := "unsaved"
	editor := EditorRevision{Source: "editor", Revision: "a", Content: &edited}
	view, e := reviewFile(root, textRequest{Path: target}, editor)
	if e != nil || view.view.Read != "unsaved" || view.view.Source != "editor" {
		t.Fatal("unsaved read", e)
	}
	if _, e := reviewFile(root, textRequest{Path: target, Content: &edited}, editor); !errors.Is(e, ErrFileEditor) {
		t.Fatal("unsaved write")
	}
	for _, binary := range [][]byte{{0xff, 1}, {1, 0, 2}, bytes.Repeat([]byte("x"), maxTextFile+1)} {
		if os.WriteFile(target, binary, 0640) != nil {
			t.Fatal("write")
		}
		if _, e = readRevision(root, target, false); !errors.Is(e, ErrFileFormat) {
			t.Fatal("binary", e)
		}
	}
}

func TestAtomicTextAndRecovery(t *testing.T) {
	root, store, target := textOwner(t)
	initial := "\ufeffone\r\ntwo\r\n"
	if os.WriteFile(target, []byte(initial), 0640) != nil {
		t.Fatal("write")
	}
	p := textProposal(t, root, target, "new\nvalue\n")
	if p.view.LineEndings != "CRLF" || p.view.Encoding != "UTF-8 BOM" || p.view.After != "new\r\nvalue\r\n" {
		t.Fatal(p.view)
	}
	always := func() bool { return true }
	before, e := store.commit("a", p, always)
	if e != nil || before.State != "applied" || string(before.Old) != initial {
		t.Fatal("commit", e)
	}
	info, _ := os.Stat(target)
	raw, _ := os.ReadFile(target)
	if info.Mode().Perm() != 0640 || string(raw) != "\ufeffnew\r\nvalue\r\n" {
		t.Fatal("preservation")
	}
	if _, e = store.commit("a", p, always); !errors.Is(e, ErrFileRevision) {
		t.Fatal("repeat", e)
	}
	snapshot, e := store.checkpoint(store.path("b", target))
	if e != nil || snapshot.ID != "" {
		t.Fatal("another account can see a checkpoint")
	}
	next := textProposal(t, root, target, "third")
	store.afterReplace = func() error { return ErrStorage }
	if _, e = store.commit("a", next, always); !errors.Is(e, ErrFileUncertain) {
		t.Fatal("missing interrupted intent", e)
	}
	store.afterReplace = nil
	current, e := readRevision(root, target, true)
	if e != nil {
		t.Fatal(e)
	}
	reconciled, e := store.reconcile(store.path("a", target), current)
	if e != nil || reconciled.State != "recovered" || !bytes.Equal(reconciled.Old, raw) {
		t.Fatal("lost before image", e)
	}
	retry := textProposal(t, root, target, "third")
	rec, e := store.commit("a", retry, always)
	if e != nil || rec.ID != reconciled.ID || rec.State != "recovered" {
		t.Fatal("blind second write")
	}
	if _, e := store.commit("a", textProposal(t, root, target, "revoked"), func() bool { return false }); e == nil {
		t.Fatal("revoked consent")
	}
}

func TestTextFileScopeAndStorageFailures(t *testing.T) {
	root, store, target := textOwner(t)
	value := "change"
	for _, n := range []string{"../other", "missing/leaf", ".env", "a/../note", ".git/HEAD", "/absolute", "content://docs/id", "file:///tmp/a", ".ssh/id_rsa"} {
		path := root.path + string(filepath.Separator) + n
		if strings.HasPrefix(n, "/") || strings.Contains(n, ":") {
			path = n
		}
		if _, e := reviewFile(root, textRequest{Path: path, Content: &value}, EditorRevision{Source: "disk"}); e == nil {
			t.Fatal("unsafe path", n)
		}
	}
	p := textProposal(t, root, target, value)
	store.beforeReplace = func() error { return ErrStorage }
	if _, e := store.commit("p", p, func() bool { return true }); !errors.Is(e, ErrStorage) {
		t.Fatal("disk failure", e)
	}
	if _, e := os.Stat(target); !os.IsNotExist(e) {
		t.Fatal("changed before durable checkpoint")
	}
	store.beforeReplace = nil
	if _, e := store.commit("p", p, func() bool { return true }); e != nil {
		t.Fatal(e)
	}
	other := filepath.Join(filepath.Dir(root.path), "other")
	if os.WriteFile(other, []byte("secure"), 0600) != nil {
		t.Fatal("other")
	}
	p = textProposal(t, root, target, "replacement")
	if os.Remove(target) != nil || os.Symlink(other, target) != nil {
		t.Fatal("link setup")
	}
	if _, e := store.commit("p", p, func() bool { return true }); e == nil {
		t.Fatal("followed link")
	}
	if b, _ := os.ReadFile(other); string(b) != "secure" {
		t.Fatal("outside write")
	}
	if os.Remove(target) != nil || os.Link(other, target) != nil {
		t.Fatal("link setup")
	}
	if _, e := readRevision(root, target, false); e == nil {
		t.Fatal("hard link")
	}
}

func TestConcurrentTextWriters(t *testing.T) {
	root, store, target := textOwner(t)
	if os.WriteFile(target, []byte("0"), 0600) != nil {
		t.Fatal("seed")
	}
	a, b := textProposal(t, root, target, "1"), textProposal(t, root, target, "2")
	var wg sync.WaitGroup
	results := make(chan error, 2)
	for _, p := range []*fileProposal{a, b} {
		wg.Go(func() { _, e := store.commit("owner", p, func() bool { return true }); results <- e })
	}
	wg.Wait()
	x, y := <-results, <-results
	if (x == nil) == (y == nil) {
		t.Fatal("wrong number of commits", x, y)
	}
	x1 := textProposal(t, root, target, "3")
	store.beforeReplace = func() error { return os.WriteFile(target, []byte("editor"), 0600) }
	if _, e := store.commit("owner", x1, func() bool { return true }); e == nil {
		t.Fatal("changed on disk")
	}
	if data, _ := os.ReadFile(target); string(data) != "editor" {
		t.Fatal("lost editor write")
	}
	store.beforeReplace = nil
	if _, e := store.commit("owner", textProposal(t, root, target, "reviewed"), func() bool { return true }); e != nil {
		t.Fatal("an edit before replacement left a false pending intent", e)
	}
}

func runFilePeer() int {
	type obj = map[string]any
	rd := bufio.NewReader(os.Stdin)
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	var prompt jsontext.Value
	var file string
	for {
		raw, e := readFrame(rd, 1<<20)
		if e != nil {
			return 0
		}
		var m frame
		if json.Unmarshal(raw, &m) != nil {
			return 1
		}
		switch m.Method {
		case "initialize":
			var q struct {
				Client struct {
					FS struct {
						Read  bool `json:"readTextFile"`
						Write bool `json:"writeTextFile"`
					} `json:"fs"`
				} `json:"clientCapabilities"`
			}
			if json.Unmarshal(m.Params, &q) != nil || !q.Client.FS.Read || !q.Client.FS.Write {
				return 2
			}
			send(frame{ID: m.ID, Result: encode(obj{"protocolVersion": 1})})
		case "session/new":
			var q struct {
				Cwd string `json:"cwd"`
			}
			if json.Unmarshal(m.Params, &q) != nil {
				return 3
			}
			file = filepath.Join(q.Cwd, "test.txt")
			send(frame{ID: m.ID, Result: encode(obj{"sessionId": "docs"})})
		case "session/prompt":
			prompt = m.ID
			send(frame{ID: encode("read"), Method: "fs/read_text_file", Params: encode(obj{"sessionId": "docs", "path": file, "line": 2, "limit": 1})})
		case "":
			if string(m.ID) == `"read"` {
				var result struct {
					Text string `json:"content"`
				}
				if json.Unmarshal(m.Result, &result) != nil || strings.TrimSpace(result.Text) != "two" {
					return 4
				}
				send(frame{ID: encode("write"), Method: "fs/write_text_file", Params: encode(obj{"sessionId": "docs", "path": file, "content": "updated\n"})})
			} else if string(m.ID) == `"write"` {
				if m.Result.Kind() != '{' {
					return 5
				}
				send(frame{Method: "session/update", Params: encode(obj{"sessionId": "docs", "update": obj{"sessionUpdate": "agent_message_chunk", "content": obj{"type": "text", "text": "Done"}}})})
				send(frame{ID: prompt, Result: encode(obj{"stopReason": "end_turn"})})
			}
		}
	}
}

func TestScopeChangesAndFileWithdrawal(t *testing.T) {
	for _, dialect := range []Preference{Stable, PreviewOnly} {
		l := host(t)
		l.spec.Preference = dialect
		l.spec.Features = ClientFeatures{FilesRead: true, Children: true}
		v := l.start()
		if _, e := l.m.createSession(t.Context(), v, l.a); e != nil {
			t.Fatal(e)
		}
		r, e := l.m.accountOwner(v, "local")
		if e != nil {
			t.Fatal(e)
		}
		c := r.process.conn
		path := filepath.Join(l.a.Workspace, "test.txt")
		if os.WriteFile(path, []byte("existing"), 0600) != nil {
			t.Fatal("seed")
		}
		send := func(method, session string, id int) {
			t.Helper()
			params := map[string]any{"path": path, "sessionId": session}
			if method == "fs/write_text_file" {
				params["content"] = "never"
			}
			if e := c.receive(encode(frame{RPC: "2.0", ID: encode(id), Method: method, Params: encode(params)})); e != nil {
				t.Fatal(e)
			}
		}
		send("fs/write_text_file", "local-example", 1)
		if len(c.Snapshot().Pending) != 0 {
			t.Fatal("write grant inherited")
		}
		send("fs/read_text_file", "local-example", 2)
		if dialect == PreviewOnly {
			if len(c.Snapshot().Pending) != 0 {
				t.Fatal("v1 callback in v2")
			}
			continue
		}
		inbox, e := l.m.decisions(v, "local")
		if e != nil || len(inbox.Pending) != 1 {
			t.Fatal("read pending", e)
		}
		d := inbox.Pending[0]
		q := localRequest{Viewer: v, Trust: true, Choice: "read", Ticket: d.Ticket, Answer: DecisionReply{Proof: d.Proof}, File: FileAction{Editor: EditorRevision{Source: "disk"}}}
		result, e := l.m.fileOperation("file_preview", q, "local")
		if e != nil || result.(FileView).Read != "existing" {
			t.Fatal("preview", e)
		}
		q.File.Review = result.(FileView).Review
		q.File.Editor.Revision = "different"
		if _, e = l.m.fileOperation("file_apply", q, "local"); !errors.Is(e, ErrFileRevision) {
			t.Fatal("changed editor", e)
		}
		if _, e = l.m.fileOperation("file_withdraw", q, "local"); e != nil {
			t.Fatal(e)
		}
		send("fs/read_text_file", "local-example", 3)
		if len(c.Snapshot().Pending) != 0 {
			t.Fatal("read survived revoke")
		}
	}
}

func TestChildCannotBroadenFileRoots(t *testing.T) {
	l, v, c := decisionHarness(t, Stable)
	r, e := l.m.accountOwner(v, "local")
	if e != nil {
		t.Fatal(e)
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	c.children = map[string]string{"child": c.controls.session}
	c.childPaths = map[string]childRoot{"child": {cwd: filepath.Dir(l.a.Workspace)}}
	if _, e := r.effectiveRoots(c, "child"); !errors.Is(e, ErrFileScope) {
		t.Fatal("escape")
	}
	c.childPaths["child"] = childRoot{cwd: filepath.Join(l.a.Workspace, "narrow"), directories: []string{}}
	roots, e := r.effectiveRoots(c, "child")
	if e != nil || len(roots) != 1 || within(roots[0], l.a.Workspace) {
		t.Fatal("wrong inherited roots", e)
	}
}

func TestFileCheckpointFollowsPrincipalAcrossRestart(t *testing.T) {
	l := host(t)
	l.spec.Features = ClientFeatures{FilesWrite: true}
	start := func(chat string) (Viewer, *run) {
		plan, e := l.m.Review(l.a, chat, l.spec)
		if e != nil {
			t.Fatal(e)
		}
		b, _, e := l.m.Start(t.Context(), l.a, plan.ID, true)
		if e != nil {
			t.Fatal(e)
		}
		v, e := l.m.Attach(b, l.a.Actor)
		if e != nil {
			t.Fatal(e)
		}
		if _, e := l.m.createSession(t.Context(), v, l.a); e != nil {
			t.Fatal(e)
		}
		r, e := l.m.accountOwner(v, l.a.Actor)
		if e != nil {
			t.Fatal(e)
		}
		return v, r
	}
	v, r := start("first-chat")
	name := filepath.Join(l.a.Workspace, "notes.txt")
	root, e := r.fileRoot(name, []string{l.a.Workspace})
	if e != nil {
		t.Fatal(e)
	}
	principal, e := l.m.filePrincipal(r, name)
	if e != nil {
		t.Fatal(e)
	}
	if _, e := l.m.files().commit(principal, textProposal(t, root, name, "\ufeffcheckpoint\r\n"), func() bool { return true }); e != nil {
		t.Fatal(e)
	}
	if e := l.m.Stop(t.Context(), v.Binding, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	cfg := l.m.cfg
	l.m.Close()
	restarted, e := NewManager(cfg)
	if e != nil {
		t.Fatal(e)
	}
	l.m = restarted
	v, _ = start("next-chat")
	q := localRequest{Viewer: v, Trust: true, File: FileAction{Path: name, Editor: EditorRevision{Source: "disk"}}}
	p, e := l.m.fileCheckpoint("file_checkpoint_preview", q, l.a.Actor)
	if e != nil || !p.(FileView).Create || p.(FileView).Before != "\ufeffcheckpoint\r\n" {
		t.Fatal("reconnect", e)
	}
	q.File.Review = p.(FileView).Review
	if e := os.Rename(l.a.Workspace, l.a.Workspace+"-old"); e != nil {
		t.Fatal(e)
	}
	if os.Mkdir(l.a.Workspace, 0700) != nil || os.WriteFile(name, []byte("\ufeffcheckpoint\r\n"), 0600) != nil {
		t.Fatal("replacement")
	}
	if _, e := l.m.fileCheckpoint("file_checkpoint_restore", q, l.a.Actor); e == nil {
		t.Fatal("old grant survived project switch")
	}
	if e := l.m.Stop(t.Context(), v.Binding, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	q.Viewer, _ = start("new-project")
	if _, e := l.m.fileCheckpoint("file_checkpoint_preview", q, l.a.Actor); e == nil {
		t.Fatal("new project inherited old checkpoint")
	}
	if e := l.m.Stop(t.Context(), q.Viewer.Binding, l.a.Actor); e != nil {
		t.Fatal(e)
	}
	if os.Rename(l.a.Workspace, l.a.Workspace+"-new") != nil || os.Rename(l.a.Workspace+"-old", l.a.Workspace) != nil {
		t.Fatal("reset")
	}
	q.Viewer, _ = start("last-chat")
	p, e = l.m.fileCheckpoint("file_checkpoint_preview", q, l.a.Actor)
	if e != nil {
		t.Fatal("old project lost checkpoint", e)
	}
	q.File.Review = p.(FileView).Review
	if _, e = l.m.fileCheckpoint("file_checkpoint_restore", q, l.a.Actor); e != nil {
		t.Fatal("restore create", e)
	}
	if _, e := os.Stat(name); !os.IsNotExist(e) {
		t.Fatal("created file still exists")
	}
}

func TestFileDecisionNeedsOneLiveWriterAndImpactConfirmation(t *testing.T) {
	l := host(t)
	l.spec.Features = ClientFeatures{FilesWrite: true}
	v := l.start()
	if _, e := l.m.createSession(t.Context(), v, l.a); e != nil {
		t.Fatal(e)
	}
	r, e := l.m.accountOwner(v, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	other, e := l.m.Attach(v.Binding, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	path := filepath.Join(l.a.Workspace, "config.toml")
	c := r.process.conn
	request := func(id int) localRequest {
		t.Helper()
		wire := frame{RPC: "2.0", ID: encode(id), Method: "fs/write_text_file", Params: encode(map[string]any{"path": path, "sessionId": r.session, "content": "setting=true\n"})}
		if e := c.receive(encode(wire)); e != nil {
			t.Fatal(e)
		}
		box, e := l.m.decisions(v, l.a.Actor)
		if e != nil || len(box.Pending) != 1 {
			t.Fatal("missing review", e)
		}
		d := box.Pending[0]
		return localRequest{Ticket: d.Ticket, Viewer: v, Trust: true, Answer: DecisionReply{Proof: d.Proof}, File: FileAction{Editor: EditorRevision{Source: "disk"}}}
	}
	q := request(10)
	denied := func(op string, q localRequest) {
		t.Helper()
		if _, e := l.m.fileOperation(op, q, l.a.Actor); e == nil {
			t.Fatal("operation did not require its owner", op)
		}
		if _, e := os.Stat(path); !os.IsNotExist(e) {
			t.Fatal("unexpected write")
		}
	}
	copy := q
	copy.Viewer = other
	denied("file_preview", copy)
	denied("file_apply", q)
	p, e := l.m.fileOperation("file_preview", q, l.a.Actor)
	if e != nil || !p.(FileView).Sensitive {
		t.Fatal("missing impact prompt", e)
	}
	q.File.Review = p.(FileView).Review
	denied("file_apply", q)
	q.File.Extra = true
	q.Answer.Action = "decline"
	if _, e := l.m.resolveDecision(v, l.a.Actor, q.Ticket, q.Answer); e != nil {
		t.Fatal(e)
	}
	denied("file_apply", q)
	q = request(11)
	p, e = l.m.fileOperation("file_preview", q, l.a.Actor)
	if e != nil {
		t.Fatal(e)
	}
	q.File.Review = p.(FileView).Review
	q.File.Extra = true
	if e := c.receive(encode(frame{RPC: "2.0", Method: "$/cancel_request", Params: encode(map[string]int{"requestId": 11})})); e != nil {
		t.Fatal(e)
	}
	denied("file_apply", q)
}
