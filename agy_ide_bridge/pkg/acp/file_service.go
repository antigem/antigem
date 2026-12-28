package acp

import (
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"path/filepath"
	"slices"
	"strings"
	"time"
)

type FileAction struct {
	Review string         `json:"review,omitempty"`
	Path   string         `json:"path,omitempty"`
	Editor EditorRevision `json:"editor,omitzero"`
	Extra  bool           `json:"extra,omitempty"`
}
type childRoot struct {
	cwd         string
	directories []string
}

// Called under the connection lock after a live child announcement. Omission
// preserves the previous scope. Null restores inheritance. Replay never grants.
func (c *Conn) trackChild(raw jsontext.Value) error {
	var event struct {
		Update struct {
			ID    string         `json:"sessionId"`
			Cwd   jsontext.Value `json:"cwd"`
			Extra jsontext.Value `json:"additionalDirectories"`
		} `json:"update"`
	}
	if json.Unmarshal(raw, &event) != nil {
		return ErrProtocol
	}
	u := event.Update
	if c.childPaths == nil {
		c.childPaths = map[string]childRoot{}
	}
	state := c.childPaths[u.ID]
	if u.Cwd != nil {
		if json.Unmarshal(u.Cwd, &state.cwd) != nil || u.Cwd.Kind() != 'n' && state.cwd == "" {
			return ErrProtocol
		}
	}
	if u.Extra != nil {
		if json.Unmarshal(u.Extra, &state.directories) != nil || len(state.directories) > 32 {
			return ErrProtocol
		}
		if u.Extra.Kind() == 'n' {
			state.directories = nil
		}
	}
	c.childPaths[u.ID] = state
	if u.Cwd != nil || u.Extra != nil {
		for k, cb := range c.incoming {
			if d := cb.decision; d != nil && d.Session != c.controls.session && d.Session != "" {
				if e := c.cancelCallback(k); e != nil {
					return e
				}
			}
		}
	}
	return nil
}

// Child declarations can narrow access to an approved tree. They cannot
// grant a new host directory, even when it is the child's advertised cwd.
func (r *run) effectiveRoots(c *Conn, id string) ([]string, error) {
	if id == "" || !c.knownSession(id) {
		return nil, ErrFileScope
	}
	base := append([]string{r.grant.Workspace}, r.roots()...)
	if id == c.controls.session {
		return base, nil
	}
	var chain []string
	for id != c.controls.session {
		if id == "" || len(chain) >= 32 || slices.Contains(chain, id) {
			return nil, ErrFileScope
		}
		chain = append(chain, id)
		id = c.children[id]
	}
	current := base
	for _, child := range slices.Backward(chain) {
		item := c.childPaths[child]
		cwd, extra := current[0], current[1:]
		if item.cwd != "" {
			cwd = item.cwd
		}
		if item.directories != nil {
			extra = item.directories
		}
		next := append([]string{cwd}, extra...)
		for _, path := range next {
			if !filepath.IsAbs(path) || filepath.Clean(path) != path || !slices.ContainsFunc(current, func(root string) bool { return within(root, path) }) {
				return nil, ErrFileScope
			}
		}
		current = next
	}
	return current, nil
}

func (r *run) fileRoot(path string, allowed []string) (workspaceRoot, error) {
	var out workspaceRoot
	for _, root := range allowed {
		if within(root, path) && len(root) > len(out.path) {
			out.path = root
		}
	}
	if out.path == "" || !r.workspaceCurrent() {
		return out, ErrFileScope
	}
	if out.path == r.grant.Workspace {
		out.identity = r.root
	} else if id := r.profile.additional[out.path]; id != nil {
		out.identity = id
	} else {
		fi, e := inspect(out.path, true)
		if e != nil {
			return workspaceRoot{}, ErrFileScope
		}
		out.identity = fi
	}
	return out, nil
}

// Checkpoints survive reconnecting with a different chat ID. Bind to the
// profile, execution principal, pinned project and actual permitted tree.
// A replacement directory at the same path must never inherit a backup.
func (m *Manager) filePrincipal(r *run, path string) (string, error) {
	base, err := r.fileRoot(path, append([]string{r.grant.Workspace}, r.roots()...))
	if err != nil {
		return "", err
	}
	primary, e := rootMark(workspaceRoot{path: r.grant.Workspace, identity: r.root})
	if e != nil {
		return "", e
	}
	selected, e := rootMark(base)
	if e != nil {
		return "", e
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return "", ErrAccount
	}
	return hashKey(m.journal.host, r.grant.Actor, r.grant.Profile, r.grant.Account, string(encode(c.auth.status)),
		r.profile.review.SHA256, r.grant.Workspace, primary, base.path, selected), nil
}

func (m *Manager) files() fileStore {
	return fileStore{base: filepath.Join(m.cfg.State, "file-checkpoints")}
}

func (c *Conn) fileOffer(f frame, d *Decision) error {
	if c.peer.Version != 1 {
		return ErrDenied
	}
	return c.prepareFileOffer(f, d)
}
func (c *Conn) prepareFileOffer(f frame, d *Decision) error {
	var q textRequest
	if json.Unmarshal(f.Params, &q) != nil || !c.knownSession(q.Session) || protectedFile(q.Path, q.Content != nil) {
		return ErrFileScope
	}
	switch f.Method {
	case "fs/read_text_file":
		if q.Content != nil || q.Line != nil && *q.Line == 0 {
			return ErrFileFormat
		}
		d.Kind = "file_read"
	case "fs/write_text_file":
		if q.Content == nil || len(*q.Content) > maxTextFile || strings.ContainsRune(*q.Content, 0) || q.Line != nil || q.Limit != nil {
			return ErrFileFormat
		}
		d.Kind = "file_write"
	default:
		return ErrDenied
	}
	d.file = &q
	d.Session = q.Session
	d.Title = q.Path
	d.Path = q.Path
	d.Start = q.Line
	d.Limit = q.Limit
	return nil
}

type effectTicket struct {
	r       *run
	view    Viewer
	key     string
	cb      *callback
	request textRequest
	roots   []string
}

func (m *Manager) effectOwner(view Viewer, actor, ticket, proof string, command bool) (effectTicket, error) {
	var t effectTicket
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(view, actor)
	if e != nil {
		return t, e
	}
	if r.writer != view.Lease || !r.grant.Write || !r.grant.Decide || !r.workspaceCurrent() || r.closedSession || r.blocked {
		return t, ErrDenied
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.auth.blocked {
		return t, ErrAccount
	}
	for key, cb := range c.incoming {
		d := cb.decision
		if r.dialect != 1 && cb.mcp == nil || cb.mcp != nil && cb.mcp.ctx.Err() != nil || d == nil || (command && d.command == nil || !command && d.file == nil) || d.Ticket != ticket || d.Proof != proof || d.claim != "" || d.Expires <= time.Now().UnixMilli() {
			continue
		}
		allowed, e := r.effectiveRoots(c, d.Session)
		if e != nil {
			return t, e
		}
		item := effectTicket{r: r, view: view, key: key, cb: cb, roots: allowed}
		if d.file != nil {
			item.request = *d.file
		}
		return item, nil
	}
	return t, ErrStale
}

// withCurrent linearizes a decision with cancellation, revocation and the
// last workspace check. File bytes and executable reviews are prepared outside both protocol locks.
func (m *Manager) withCurrent(t effectTicket, fn func(*Conn) error) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(t.view, t.r.grant.Actor)
	if e != nil || r != t.r || r.writer != t.view.Lease || !r.workspaceCurrent() || !r.grant.Decide || r.closedSession || r.blocked {
		return ErrStale
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	cb := c.incoming[t.key]
	if cb != t.cb || cb.mcp != nil && cb.mcp.ctx.Err() != nil || c.auth.blocked || cb.decision.Expires <= time.Now().UnixMilli() {
		return ErrStale
	}
	allowed, e := r.effectiveRoots(c, cb.decision.Session)
	if e != nil || !slices.Equal(t.roots, allowed) {
		return ErrStale
	}
	return fn(c)
}

func (m *Manager) fileOperation(op string, q localRequest, actor string) (any, error) {
	if op == "file_withdraw" {
		r, e := m.accountOwner(q.Viewer, actor)
		if e != nil {
			return nil, e
		}
		if !q.Trust {
			return nil, ErrDenied
		}
		c := r.process.conn
		c.mu.Lock()
		defer c.mu.Unlock()
		switch q.Choice {
		case "read":
			if grant := c.mcpTools["read_text_file"]; grant != nil {
				grant.cancel()
			}
			c.features.FilesRead = false
		case "write":
			if grant := c.mcpTools["write_text_file"]; grant != nil {
				grant.cancel()
			}
			c.features.FilesWrite = false
		default:
			return nil, ErrDenied
		}
		for k, cb := range c.incoming {
			if cb.decision != nil && cb.decision.Kind == "file_"+q.Choice {
				if e = c.cancelCallback(k); e != nil {
					return nil, e
				}
			}
		}
		return struct{}{}, nil
	}
	if strings.HasPrefix(op, "file_checkpoint") {
		return m.fileCheckpoint(op, q, actor)
	}
	t, e := m.effectOwner(q.Viewer, actor, q.Ticket, q.Answer.Proof, false)
	if e != nil {
		return nil, e
	}
	root, e := t.r.fileRoot(t.request.Path, t.roots)
	if e != nil {
		return nil, e
	}
	p, e := reviewFile(root, t.request, q.File.Editor)
	if e != nil {
		return nil, e
	}
	if op == "file_preview" {
		e = m.withCurrent(t, func(c *Conn) error {
			if t.cb.decision.claim != "" {
				return ErrStale
			}
			if t.cb.previews == nil {
				t.cb.previews = map[string]*fileProposal{}
			}
			if len(t.cb.previews) >= 8 && t.cb.previews[q.Viewer.Lease] == nil {
				return ErrCapacity
			}
			t.cb.previews[q.Viewer.Lease] = p
			return nil
		})
		return p.view, e
	}
	if op != "file_apply" || !q.Trust {
		return nil, ErrDenied
	}
	principal, e := m.filePrincipal(t.r, t.request.Path)
	if e != nil {
		return nil, e
	}
	var original *fileProposal
	e = m.withCurrent(t, func(c *Conn) error {
		d := t.cb.decision
		original = t.cb.previews[q.Viewer.Lease]
		if original == nil || original.view.Review != q.File.Review || d.claim != "" {
			return ErrStale
		}
		if !original.original.matches(p.original) || original.editor != p.editor || original.view.Read != p.view.Read ||
			original.view.After != p.view.After {
			return ErrFileRevision
		}
		if original.view.Sensitive && !q.File.Extra {
			return ErrDenied
		}
		d.claim = q.Viewer.Lease
		return nil
	})
	if e != nil {
		return nil, e
	}
	out := original.view
	response := encode(map[string]string{"content": out.Read})
	if t.request.Content != nil {
		files := m.files()
		rec, e := files.commit(principal, original, func() bool { return m.withCurrent(t, func(*Conn) error { return nil }) == nil })
		if e != nil {
			_ = m.withCurrent(t, func(c *Conn) error { t.cb.decision.claim = ""; t.cb.previews = nil; return nil })
			return nil, e
		}
		out.Receipt = rec.ID
		out.Outcome = rec.State
		response = encode(struct{}{})
	}
	e = m.withCurrent(t, func(c *Conn) error {
		if out.Receipt != "" {
			if t.r.changedFiles == nil {
				t.r.changedFiles = map[string]string{}
			}
			t.r.changedFiles[out.Path] = out.Receipt
		}
		return c.answer(t.key, t.cb, frame{ID: t.cb.id, Result: response}, "answered")
	})
	if e != nil && t.request.Content != nil {
		return nil, ErrFileUncertain
	}
	return out, e
}

// Checkpoint review is a user operation, distinct from an agent callback.
// The same authenticated profile can reconcile an exact path after restart.
func (m *Manager) fileCheckpoint(op string, q localRequest, actor string) (any, error) {
	r, e := m.accountOwner(q.Viewer, actor)
	if e != nil {
		return nil, e
	}
	c := r.process.conn
	c.mu.Lock()
	permitted := (r.dialect == 1 || c.hasMCPTool("write_text_file")) && c.features.FilesWrite && !c.auth.blocked
	c.mu.Unlock()
	if !permitted {
		return nil, ErrDenied
	}
	if op == "file_checkpoints" {
		m.mu.Lock()
		defer m.mu.Unlock()
		return map[string]any{"paths": sortedMap(r.changedFiles)}, nil
	}
	name := q.File.Path
	if q.File.Editor.Source != "disk" || q.File.Editor.Content != nil {
		return nil, ErrFileEditor
	}
	root, e := r.fileRoot(name, append([]string{r.grant.Workspace}, r.roots()...))
	if e != nil {
		return nil, e
	}
	now, e := readRevision(root, name, true)
	if e != nil {
		return nil, e
	}
	principal, e := m.filePrincipal(r, name)
	if e != nil {
		return nil, e
	}
	store := m.files()
	lock, e := store.guard(name)
	if e != nil {
		return nil, e
	}
	record, e := store.reconcile(store.path(principal, name), now)
	lock.Close()
	if e != nil {
		return nil, e
	}
	if record.ID == "" || record.After != now.sum || record.State == "unchanged" {
		return nil, ErrFileRevision
	}
	out := FileView{Path: name, Source: "checkpoint", Encoding: "UTF-8", LineEndings: endings(string(record.Old)),
		Before: string(now.data), After: string(record.Old), Revision: now.sum, Receipt: record.ID, Outcome: record.State,
		Review: rand.Text(), Sensitive: highImpact(name), Create: record.Before == "absent"}
	if strings.HasPrefix(out.After, "\ufeff") {
		out.Encoding = "UTF-8 BOM"
		out.After = strings.TrimPrefix(out.After, "\ufeff")
	}
	if op == "file_checkpoint_preview" {
		p := &fileProposal{view: out, original: now, replace: record.Old, remove: record.Before == "absent", editor: q.File.Editor.Revision}
		m.mu.Lock()
		if r.undo == nil {
			r.undo = map[string]*fileProposal{}
		}
		r.undo[q.Viewer.Lease] = p
		m.mu.Unlock()
		return out, nil
	}
	if op != "file_checkpoint_restore" || !q.Trust {
		return nil, ErrDenied
	}
	m.mu.Lock()
	approved := r.undo[q.Viewer.Lease]
	delete(r.undo, q.Viewer.Lease)
	m.mu.Unlock()
	if approved == nil || approved.view.Review != q.File.Review || approved.view.Receipt != record.ID || approved.view.Path != name ||
		approved.editor != q.File.Editor.Revision || approved.view.Sensitive && !q.File.Extra || !approved.original.matches(now) {
		return nil, ErrStale
	}
	rec, e := store.commit(principal, approved, func() bool {
		if current, e := m.accountOwner(q.Viewer, actor); e != nil || current != r {
			return false
		}
		c.mu.Lock()
		defer c.mu.Unlock()
		return (r.dialect == 1 || c.hasMCPTool("write_text_file")) && c.features.FilesWrite && !c.auth.blocked
	})
	if e != nil {
		return nil, e
	}
	out.Outcome = rec.State
	out.Receipt = rec.ID
	m.mu.Lock()
	delete(r.changedFiles, name)
	m.mu.Unlock()
	return out, nil
}
