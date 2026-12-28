package acp

import (
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json/v2"
	"errors"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"golang.org/x/text/unicode/norm"
)

var (
	ErrFileScope     = errors.New("outside granted text-file scope")
	ErrFileRevision  = errors.New("file revision changed")
	ErrFileFormat    = errors.New("unsupported text file")
	ErrFileEditor    = errors.New("editor revision changed")
	ErrFileLocked    = errors.New("another file operation in progress")
	ErrFileUncertain = errors.New("write requires reconciliation")
)

const maxTextFile = 256 << 10

type textRequest struct {
	Session string  `json:"sessionId"`
	Path    string  `json:"path"`
	Line    *uint32 `json:"line,omitzero"`
	Limit   *uint32 `json:"limit,omitzero"`
	Content *string `json:"content,omitzero"`
}
type EditorRevision struct {
	Source   string  `json:"source"`
	Revision string  `json:"revision,omitempty"`
	Content  *string `json:"content,omitzero"`
}
type FileView struct {
	Sensitive   bool   `json:"sensitive"`
	Path        string `json:"path"`
	Source      string `json:"source"`
	Encoding    string `json:"encoding"`
	LineEndings string `json:"endings"`
	Before      string `json:"before"`
	After       string `json:"after"`
	Read        string `json:"read"`
	Create      bool   `json:"create"`
	Revision    string `json:"revision"`
	Review      string `json:"review"`
	Receipt     string `json:"receipt,omitempty"`
	Outcome     string `json:"outcome,omitempty"`
}

type workspaceRoot struct {
	path     string
	identity os.FileInfo
}

type fileRevision struct {
	root         workspaceRoot
	parent, info os.FileInfo
	rel          string
	data         []byte
	sum          string
}

type fileProposal struct {
	view     FileView
	original fileRevision
	editor   string
	replace  []byte
	request  textRequest
	remove   bool
}

func fileHash(data []byte) string {
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:])
}

func protectedFile(path string, write bool) bool {
	if !filepath.IsAbs(path) || filepath.Clean(path) != path || len(path) > 4096 || !authText(path, 4096) ||
		!norm.NFC.IsNormalString(path) || strings.ContainsAny(path, "\n\r\x00") || strings.HasPrefix(path, `\\`) || strings.HasPrefix(path, "//") {
		return true
	}
	if runtime.GOOS != "windows" {
		for _, system := range []string{"/proc", "/sys", "/dev"} {
			if within(system, path) {
				return true
			}
		}
	}
	tail := strings.TrimPrefix(path, filepath.VolumeName(path))
	if strings.Contains(tail, ":") || runtime.GOOS != "windows" && strings.Contains(tail, "\\") {
		return true
	}
	for _, part := range strings.Split(filepath.ToSlash(tail), "/") {
		if part == "" {
			continue
		}
		name := strings.ToLower(part)
		switch name {
		case ".git", ".hg", ".svn", ".ssh", ".gnupg", ".aws", ".azure", ".kube", ".docker", ".config", ".antigem_bridge", ".antigem",
			".netrc", ".npmrc", ".pypirc", ".gitconfig", ".git-credentials", "known_hosts", "authorized_keys", "id_ed25519", "id_rsa",
			"keystore", "credentials", "credentials.json", "keychain", "secrets", ".envrc":
			return true
		}
		if write {
			switch name {
			case ".github", ".gitlab", ".gitlab-ci.yml", ".githooks", "hooks", ".husky", ".idea", ".vscode", ".cursor", ".claude", ".codex",
				".mcp.json", "mcp.json", "agents.md", "claude.md", "gemini.md", ".bashrc", ".zshrc", ".profile", ".bash_profile",
				"settings.json", "gradlew", "gradlew.bat", "makefile", "package.json", "build.gradle", "build.gradle.kts":
				return true
			}
		}
		if strings.HasSuffix(name, ".") || strings.HasSuffix(name, " ") || name == ".env" || strings.HasPrefix(name, ".env.") ||
			strings.HasSuffix(name, ".pem") || strings.HasSuffix(name, ".key") || strings.HasSuffix(name, ".p12") ||
			strings.HasSuffix(name, ".jks") || strings.HasSuffix(name, ".pfx") || strings.Contains(name, "secret") ||
			strings.HasPrefix(name, "token.") || strings.HasPrefix(name, "credential.") {
			return true
		}
	}
	return false
}

// Open the exact reviewed parent under the pinned root. No ancestor may be
// created or resolved through a link, junction, alternate stream or alias.
func directoryFor(root workspaceRoot, rel string) (*os.Root, os.FileInfo, error) {
	verified, e := inspect(root.path, true)
	if e != nil || !os.SameFile(verified, root.identity) || !filepath.IsLocal(rel) || rel == "." {
		return nil, nil, ErrFileScope
	}
	current, e := os.OpenRoot(root.path)
	if e != nil {
		return nil, nil, ErrFileScope
	}
	fail := func() (*os.Root, os.FileInfo, error) { current.Close(); return nil, nil, ErrFileScope }
	info, e := current.Stat(".")
	if e != nil || !os.SameFile(info, root.identity) {
		return fail()
	}
	parent := filepath.Dir(rel)
	if parent != "." {
		for _, part := range strings.Split(parent, string(filepath.Separator)) {
			item, e := current.Lstat(part)
			if e != nil || !item.IsDir() || item.Mode()&os.ModeSymlink != 0 || !plainDirectory(item) {
				return fail()
			}
			child, e := current.OpenRoot(part)
			if e != nil {
				return fail()
			}
			current.Close()
			current = child
			info, e = current.Stat(".")
			if e != nil || !os.SameFile(item, info) {
				return fail()
			}
		}
	}
	return current, info, nil
}

func readRevision(root workspaceRoot, target string, write bool) (fileRevision, error) {
	var rev fileRevision
	if protectedFile(target, write) || !within(root.path, target) {
		return rev, ErrFileScope
	}
	rel, e := filepath.Rel(root.path, target)
	if e != nil {
		return rev, ErrFileScope
	}
	parent, identity, e := directoryFor(root, rel)
	if e != nil {
		return rev, e
	}
	defer parent.Close()
	rev = fileRevision{root: root, parent: identity, rel: rel, sum: "absent"}
	leaf := filepath.Base(rel)
	info, e := parent.Lstat(leaf)
	if errors.Is(e, fs.ErrNotExist) && write {
		return rev, nil
	}
	if e != nil {
		return rev, ErrSession
	}
	if !info.Mode().IsRegular() || !plainFile(info, write) || info.Mode()&(os.ModeSetuid|os.ModeSetgid) != 0 {
		return rev, ErrFileScope
	}
	if info.Size() > maxTextFile {
		return rev, ErrFileFormat
	}
	f, e := parent.OpenFile(leaf, os.O_RDONLY|readGuard, 0)
	if e != nil {
		return rev, ErrFileScope
	}
	defer f.Close()
	current, e := f.Stat()
	if e != nil || !os.SameFile(current, info) || !current.Mode().IsRegular() || !plainFile(current, write) {
		return rev, ErrFileRevision
	}
	if !safeHandle(f, write) {
		return rev, ErrFileScope
	}
	data, e := io.ReadAll(io.LimitReader(f, maxTextFile+1))
	after, statErr := f.Stat()
	if e != nil || statErr != nil || len(data) > maxTextFile || int64(len(data)) != info.Size() || !after.ModTime().Equal(info.ModTime()) || after.Mode() != info.Mode() {
		return rev, ErrFileRevision
	}
	if !utf8.Valid(data) || bytes.IndexByte(data, 0) >= 0 {
		return rev, ErrFileFormat
	}
	rev.info = info
	rev.data = data
	rev.sum = fileHash(data)
	return rev, nil
}
func (r fileRevision) matches(next fileRevision) bool {
	if next.sum != r.sum || next.root.path != r.root.path || !os.SameFile(next.root.identity, r.root.identity) || !os.SameFile(next.parent, r.parent) {
		return false
	}
	if r.info == nil || next.info == nil {
		return r.info == nil && next.info == nil
	}
	return os.SameFile(next.info, r.info) && next.info.Mode() == r.info.Mode() && next.info.ModTime().Equal(r.info.ModTime())
}

func endings(s string) string {
	crlf := strings.Count(s, "\r\n")
	lines := strings.Count(s, "\n")
	cr := strings.Count(s, "\r")
	switch {
	case crlf > 0 && crlf == lines && crlf == cr:
		return "CRLF"
	case cr > 0 && lines == 0:
		return "CR"
	case cr > 0:
		return "mixed"
	case lines > 0:
		return "LF"
	default:
		return "none"
	}
}
func textRange(s string, start, limit *uint32) (string, error) {
	line := uint32(1)
	if start != nil {
		if *start == 0 {
			return "", ErrFileFormat
		}
		line = *start
	}
	if limit != nil && *limit == 0 {
		return "", nil
	}
	begin := -1
	var count uint32
	for pos := 0; pos < len(s); {
		if line == 1 && begin < 0 {
			begin = pos
		}
		i := strings.IndexAny(s[pos:], "\r\n")
		if i < 0 {
			pos = len(s)
		} else {
			pos += i + 1
			if s[pos-1] == '\r' && pos < len(s) && s[pos] == '\n' {
				pos++
			}
		}
		if line > 1 {
			line--
			continue
		}
		count++
		if count > 20000 {
			return "", ErrCapacity
		}
		if limit != nil && count >= *limit {
			return s[begin:pos], nil
		}
	}
	if begin < 0 {
		return "", nil
	}
	return s[begin:], nil
}

func highImpact(path string) bool {
	switch strings.ToLower(filepath.Ext(path)) {
	case ".sh", ".cmd", ".bat", ".ps1", ".toml", ".ini", ".conf", ".config", ".yml", ".yaml", ".gradle":
		return true
	}
	for _, part := range strings.Split(filepath.ToSlash(path), "/") {
		switch strings.ToLower(part) {
		case ".github", ".gitlab", ".gitlab-ci.yml", ".githooks", "hooks", ".husky", ".idea", ".vscode", ".cursor", ".claude", ".codex",
			".mcp.json", "mcp.json", "agents.md", "claude.md", "gemini.md", ".bashrc", ".zshrc", ".profile", ".bash_profile",
			"settings.json", "gradlew", "gradlew.bat", "makefile", "package.json", "build.gradle", "build.gradle.kts":
			return true
		}
	}
	return false
}

func reviewFile(root workspaceRoot, q textRequest, editor EditorRevision) (*fileProposal, error) {
	write := q.Content != nil
	if editor.Source != "disk" && editor.Source != "editor" {
		return nil, ErrFileEditor
	}
	if editor.Source == "editor" && (write || editor.Content == nil || editor.Revision == "") {
		return nil, ErrFileEditor
	}
	if editor.Source == "disk" && editor.Content != nil {
		return nil, ErrFileEditor
	}
	before, e := readRevision(root, q.Path, write)
	if e != nil {
		return nil, e
	}
	data := before.data
	if editor.Content != nil {
		if len(*editor.Content) > maxTextFile || strings.ContainsRune(*editor.Content, 0) {
			return nil, ErrFileFormat
		}
		data = []byte(*editor.Content)
	}
	input := string(data)
	v := FileView{Path: q.Path, Source: editor.Source, Revision: before.sum, Encoding: "UTF-8", Review: rand.Text(), Sensitive: write && highImpact(q.Path)}
	bom := strings.HasPrefix(input, "\ufeff")
	if bom {
		v.Encoding = "UTF-8 BOM"
		input = strings.TrimPrefix(input, "\ufeff")
	}
	v.LineEndings = endings(input)
	p := &fileProposal{view: v, request: q, original: before, editor: hashKey(editor.Source, editor.Revision, fileHash(data))}
	if !write {
		p.view.Read, e = textRange(input, q.Line, q.Limit)
		return p, e
	}
	if q.Line != nil || q.Limit != nil || strings.ContainsRune(*q.Content, 0) || len(*q.Content) > maxTextFile || !utf8.ValidString(*q.Content) {
		return nil, ErrFileFormat
	}
	if v.LineEndings == "mixed" {
		return nil, ErrFileFormat
	}
	next := *q.Content
	if before.info != nil {
		next = strings.TrimPrefix(next, "\ufeff")
		switch v.LineEndings {
		case "CRLF", "LF", "CR":
			next = strings.ReplaceAll(strings.ReplaceAll(next, "\r\n", "\n"), "\r", "\n")
			if v.LineEndings == "CRLF" {
				next = strings.ReplaceAll(next, "\n", "\r\n")
			}
			if v.LineEndings == "CR" {
				next = strings.ReplaceAll(next, "\n", "\r")
			}
		}
	}
	if before.info == nil && strings.HasPrefix(next, "\ufeff") {
		next = strings.TrimPrefix(next, "\ufeff")
		bom = true
		p.view.Encoding = "UTF-8 BOM"
	}
	p.view.LineEndings = endings(next)
	if p.view.LineEndings == "mixed" {
		return nil, ErrFileFormat
	}
	p.view.Before = input
	p.view.After = next
	p.view.Create = before.info == nil
	if bom {
		next = "\ufeff" + next
	}
	if len(next) > maxTextFile || max(strings.Count(next, "\n"), strings.Count(next, "\r")) > 20000 {
		return nil, ErrCapacity
	}
	p.replace = []byte(next)
	return p, nil
}

// Checkpoints are separate from the small receipt journal. Only the current
// account, project and root can look up an exact-path backup. The application
// never runs repository hooks to make an undo copy.
type fileRecord struct {
	ID     string `json:"id"`
	State  string `json:"state"`
	Old    []byte `json:"old"`
	Before string `json:"before"`
	After  string `json:"after"`
	Time   int64  `json:"time"`
	Mode   uint32 `json:"mode"`
}

type fileStore struct {
	base string
	// Injectable fault points for the offline recovery suite.
	beforeReplace func() error
	afterReplace  func() error
}

var checkpointMu sync.Mutex

func (s fileStore) path(owner, target string) string {
	return filepath.Join(s.base, hashKey(owner, target)+".json")
}

func (s fileStore) checkpoint(path string) (fileRecord, error) {
	var rec fileRecord
	info, e := os.Lstat(path)
	if errors.Is(e, os.ErrNotExist) {
		return rec, nil
	}
	if e != nil || !info.Mode().IsRegular() || info.Size() > 512<<10 {
		return rec, ErrStorage
	}
	buf, e := os.ReadFile(path)
	if e != nil || json.Unmarshal(buf, &rec, json.RejectUnknownMembers(true)) != nil || rec.ID == "" ||
		rec.Before != "absent" && fileHash(rec.Old) != rec.Before {
		return fileRecord{}, ErrStorage
	}
	return rec, nil
}

func (s fileStore) record(path string, rec fileRecord) error {
	buf, e := json.Marshal(rec)
	if e != nil {
		return ErrStorage
	}
	tmp, e := os.CreateTemp(s.base, ".pending-")
	if e != nil {
		return ErrStorage
	}
	name := tmp.Name()
	defer os.Remove(name)
	_, e = tmp.Write(buf)
	if e == nil {
		e = tmp.Sync()
	}
	done := tmp.Close()
	if e != nil || done != nil || os.Rename(name, path) != nil {
		return ErrStorage
	}
	return syncFolder(s.base)
}

func (s fileStore) guard(path string) (*os.File, error) {
	if os.MkdirAll(s.base, 0700) != nil {
		return nil, ErrStorage
	}
	if _, e := inspect(s.base, true); e != nil {
		return nil, ErrStorage
	}
	slot := filepath.Join(s.base, hashKey(strings.ToLower(path))[:3]+".lock")
	if fi, e := os.Lstat(slot); e == nil && !fi.Mode().IsRegular() {
		return nil, ErrStorage
	}
	f, e := os.OpenFile(slot, os.O_CREATE|os.O_RDWR, 0600)
	if e != nil {
		return nil, ErrStorage
	}
	if !lockTextFile(f) {
		f.Close()
		return nil, ErrFileLocked
	}
	return f, nil
}

func (s fileStore) reconcile(path string, rev fileRevision) (fileRecord, error) {
	rec, e := s.checkpoint(path)
	if e != nil || rec.ID == "" || rec.State != "prepared" {
		return rec, e
	}
	switch rev.sum {
	case rec.After:
		rec.State = "recovered"
	case rec.Before:
		rec.State = "unchanged"
	default:
		return rec, ErrFileUncertain
	}
	return rec, s.record(path, rec)
}

func (s fileStore) commit(owner string, p *fileProposal, stillValid func() bool) (fileRecord, error) {
	var empty fileRecord
	lock, e := s.guard(p.view.Path)
	if e != nil {
		return empty, e
	}
	defer lock.Close()
	now, e := readRevision(p.original.root, p.view.Path, true)
	if e != nil || !now.matches(p.original) {
		return empty, ErrFileRevision
	}
	path := s.path(owner, p.view.Path)
	previous, e := s.reconcile(path, now)
	if e != nil {
		return empty, e
	}
	if p.remove && now.info == nil {
		return empty, ErrFileRevision
	}
	after := fileHash(p.replace)
	if p.remove {
		after = "absent"
	}
	if previous.State == "recovered" && previous.After == after && now.sum == after {
		return previous, nil
	}
	if now.sum == after {
		return fileRecord{State: "unchanged", After: after}, nil
	}
	dir, parent, e := directoryFor(now.root, now.rel)
	if e != nil || !os.SameFile(parent, now.parent) {
		if dir != nil {
			dir.Close()
		}
		return empty, ErrFileRevision
	}
	defer dir.Close()
	leaf := filepath.Base(now.rel)
	name := ".antigem-" + rand.Text() + ".tmp"
	mode := fs.FileMode(0600)
	if now.info != nil {
		mode = now.info.Mode().Perm()
	}
	if !p.remove {
		f, e := dir.OpenFile(name, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
		if e != nil {
			return empty, ErrStorage
		}
		defer dir.Remove(name)
		_, e = f.Write(p.replace)
		if e == nil {
			e = f.Chmod(mode)
		}
		if e == nil && now.info != nil && !sameOwner(now.info, f) {
			e = ErrFileScope
		}
		if e == nil {
			e = f.Sync()
		}
		closed := f.Close()
		if e != nil || closed != nil {
			return empty, ErrStorage
		}
	}
	rec := fileRecord{ID: rand.Text(), State: "prepared", Before: now.sum, After: after, Old: now.data, Time: time.Now().UnixMilli(), Mode: uint32(mode)}
	if e = s.prepareRecord(path, rec); e != nil {
		return empty, e
	}
	// The rename has not been attempted yet. An observed conflict or
	// withdrawal must not leave a false, unresolved intent behind.
	abort := func(cause error) (fileRecord, error) {
		if previous.ID != "" {
			if s.record(path, previous) != nil {
				return empty, ErrFileUncertain
			}
		} else if os.Remove(path) != nil || syncFolder(s.base) != nil {
			return empty, ErrFileUncertain
		}
		return empty, cause
	}
	if s.beforeReplace != nil {
		if err := s.beforeReplace(); err != nil {
			return abort(err)
		}
	}
	current, e := readRevision(now.root, p.view.Path, true)
	if e != nil || !current.matches(now) || !stillValid() {
		return abort(ErrFileRevision)
	}
	if p.remove {
		e = dir.Remove(leaf)
	} else if now.info == nil {
		// Never overwrite a concurrently created target.
		if e = dir.Link(name, leaf); e == nil {
			e = dir.Remove(name)
		}
	} else {
		e = replaceFile(dir, name, leaf)
	}
	if e != nil {
		return empty, ErrFileUncertain
	}
	if s.afterReplace != nil && s.afterReplace() != nil {
		return empty, ErrFileUncertain
	}
	if syncFolder(filepath.Dir(p.view.Path)) != nil {
		return empty, ErrFileUncertain
	}
	result, e := readRevision(now.root, p.view.Path, true)
	if e != nil || result.sum != after || !os.SameFile(parent, result.parent) {
		return empty, ErrFileUncertain
	}
	rec.State = "applied"
	if s.record(path, rec) != nil {
		return empty, ErrFileUncertain
	}
	return rec, nil
}

func (s fileStore) prepareRecord(path string, rec fileRecord) error {
	checkpointMu.Lock()
	defer checkpointMu.Unlock()
	items, e := os.ReadDir(s.base)
	if e != nil {
		return ErrStorage
	}
	count := 0
	var total int64
	for _, file := range items {
		if !strings.HasSuffix(file.Name(), ".json") || file.Name() == filepath.Base(path) {
			continue
		}
		info, e := file.Info()
		if e != nil {
			return ErrStorage
		}
		total += info.Size()
		count++
	}
	if count >= 1024 || total > 128<<20 {
		return ErrStorage
	}
	return s.record(path, rec)
}
