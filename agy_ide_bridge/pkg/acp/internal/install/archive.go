// Package install owns artifacts exclusively within a bridge-private store.
// Only typed operations are exposed to the app. Discovery never calls these.
package install

import (
	"archive/tar"
	"archive/zip"
	"bufio"
	"compress/bzip2"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"unicode/utf8"

	"golang.org/x/text/unicode/norm"
)

var (
	ErrUnsafe    = errors.New("unsafe installation")
	ErrIntegrity = errors.New("integrity mismatch")
	ErrPolicy    = errors.New("platform policy")
	ErrStale     = errors.New("stale installation")
	ErrBusy      = errors.New("installation in use")
	ErrRuntime   = errors.New("missing runtime")
	ErrSpace     = errors.New("insufficient space")
	ErrFetch     = errors.New("acquisition interrupted")
)

const (
	maxPayload  = 512 << 20
	maxExpanded = 1536 << 20
	maxFiles    = 100000
	maxRatio    = 200
	reserve     = 64 << 20
)

func hexSum(data []byte) string {
	s := sha256.Sum256(data)
	return hex.EncodeToString(s[:])
}

func digestFile(ctx context.Context, file string, max int64) (string, error) {
	info, err := os.Lstat(file)
	if err != nil || !info.Mode().IsRegular() || info.Size() > max {
		return "", ErrUnsafe
	}
	f, err := os.Open(file)
	if err != nil {
		return "", ErrUnsafe
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, io.LimitReader(cancelReader{ctx, f}, max+1))
	end, e := f.Stat()
	if err != nil || e != nil || n != info.Size() || !os.SameFile(info, end) || !info.ModTime().Equal(end.ModTime()) {
		return "", ErrIntegrity
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

type cancelReader struct {
	ctx context.Context
	io.Reader
}

func (r cancelReader) Read(b []byte) (int, error) {
	if err := r.ctx.Err(); err != nil {
		return 0, err
	}
	return r.Reader.Read(b)
}

func relative(raw string) (string, error) {
	if raw == "" || len(raw) > 1024 || !utf8.ValidString(raw) || strings.ContainsAny(raw, "\\\x00:*?\"<>|") || !norm.NFC.IsNormalString(raw) {
		return "", ErrUnsafe
	}
	raw = strings.TrimPrefix(raw, "./")
	if !fs.ValidPath(raw) || raw == "." || !filepath.IsLocal(filepath.FromSlash(raw)) || strings.Count(raw, "/") > 48 {
		return "", ErrUnsafe
	}
	for _, part := range strings.Split(raw, "/") {
		if len(part) > 250 || strings.HasSuffix(part, ".") || strings.HasSuffix(part, " ") {
			return "", ErrUnsafe
		}
		for _, ch := range part {
			if ch < 32 || ch == 127 {
				return "", ErrUnsafe
			}
		}
		base := strings.ToUpper(strings.SplitN(part, ".", 2)[0])
		switch base {
		case "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$":
			return "", ErrUnsafe
		}
		if len(base) == 4 && (strings.HasPrefix(base, "COM") || strings.HasPrefix(base, "LPT")) && base[3] >= '0' && base[3] <= '9' {
			return "", ErrUnsafe
		}
	}
	return raw, nil
}

type extractor struct {
	context.Context
	root      *os.Root
	command   string
	size, max int64
	seen      map[string]string
	entries   map[string]bool
}

func (x *extractor) add(raw string, dir bool, size int64, reader io.Reader, executable bool) error {
	if err := x.Err(); err != nil {
		return err
	}
	if dir {
		raw = strings.TrimSuffix(raw, "/")
		if raw == "." {
			return nil
		}
	}
	name, err := relative(raw)
	if err != nil || x.entries[name] || size < 0 || size > maxPayload || size > x.max-x.size || len(x.entries) >= maxFiles || dir && size != 0 {
		return ErrUnsafe
	}
	for p := name; p != "."; p = path.Dir(p) {
		k := strings.ToLower(p)
		if prior, exists := x.seen[k]; exists && prior != p {
			return ErrUnsafe
		}
		x.seen[k] = p
		if len(x.seen) > maxFiles {
			return ErrUnsafe
		}
	}
	x.entries[name] = true
	native := filepath.FromSlash(name)
	if dir {
		return x.root.MkdirAll(native, 0700)
	}
	if err := x.root.MkdirAll(filepath.Dir(native), 0700); err != nil {
		return ErrUnsafe
	}
	mode := fs.FileMode(0600)
	if name == x.command || executable {
		mode = 0700
	}
	f, err := x.root.OpenFile(native, os.O_CREATE|os.O_EXCL|os.O_WRONLY, mode)
	if err != nil {
		return ErrUnsafe
	}
	n, e := io.Copy(f, io.LimitReader(cancelReader{x, reader}, size+1))
	if e == nil {
		e = f.Sync()
	}
	closeErr := f.Close()
	if e != nil || closeErr != nil || n != size {
		return ErrIntegrity
	}
	x.size += size
	return nil
}

func (x *extractor) zip(file string) error {
	z, e := zip.OpenReader(file)
	if e != nil {
		return ErrUnsafe
	}
	defer z.Close()
	if len(z.File) > maxFiles {
		return ErrUnsafe
	}
	for _, entry := range z.File {
		mode := entry.Mode()
		if (!mode.IsRegular() && !mode.IsDir()) || entry.Flags&1 != 0 || entry.UncompressedSize64 > maxPayload {
			return ErrUnsafe
		}
		r, e := entry.Open()
		if e != nil {
			return ErrUnsafe
		}
		err := x.add(entry.Name, mode.IsDir(), int64(entry.UncompressedSize64), r, mode&0111 != 0)
		r.Close()
		if err != nil {
			return err
		}
	}
	return nil
}

func (x *extractor) tar(stream io.Reader) error {
	limited := &io.LimitedReader{R: cancelReader{x, stream}, N: x.max + 32<<20}
	t := tar.NewReader(limited)
	for count := 0; count <= maxFiles; count++ {
		h, e := t.Next()
		if e == io.EOF {
			if _, err := io.Copy(io.Discard, limited); err != nil || limited.N == 0 {
				return ErrIntegrity
			}
			return nil
		}
		if e != nil || h.Linkname != "" || h.Mode&07000 != 0 {
			return ErrUnsafe
		}
		switch h.Typeflag {
		case tar.TypeDir, tar.TypeReg, tar.TypeRegA:
		default:
			return ErrUnsafe
		}
		if err := x.add(h.Name, h.Typeflag == tar.TypeDir, h.Size, t, h.Mode&0111 != 0); err != nil {
			return err
		}
	}
	return ErrUnsafe
}

func extract(ctx context.Context, file, dir, command string, available uint64) error {
	command, err := relative(strings.ReplaceAll(command, "\\", "/"))
	if err != nil {
		return err
	}
	f, err := os.Open(file)
	if err != nil {
		return err
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.Size() <= 0 || st.Size() > maxPayload {
		return ErrUnsafe
	}
	root, err := os.OpenRoot(dir)
	if err != nil {
		return err
	}
	defer root.Close()
	if available < reserve+uint64(st.Size()) {
		return ErrSpace
	}
	maxSize := min(int64(maxExpanded), st.Size()*maxRatio, int64(min(available-reserve, uint64(maxExpanded))))
	x := extractor{ctx, root, command, 0, maxSize, map[string]string{}, map[string]bool{}}
	r := bufio.NewReader(f)
	header, _ := r.Peek(4)
	switch {
	case strings.HasPrefix(string(header), "PK\x03\x04"):
		err = x.zip(file)
	case strings.HasPrefix(string(header), "\x1f\x8b"):
		g, e := gzip.NewReader(r)
		if e != nil {
			return ErrUnsafe
		}
		err = x.tar(g)
		if e = g.Close(); err == nil {
			err = e
		}
	case strings.HasPrefix(string(header), "BZh"):
		err = x.tar(bzip2.NewReader(r))
	case strings.HasPrefix(string(header), "\x7fELF"), strings.HasPrefix(string(header), "MZ"),
		string(header) == "\xcf\xfa\xed\xfe", string(header) == "\xca\xfe\xba\xbe", string(header) == "\xca\xfe\xba\xbf":
		err = x.add(command, false, st.Size(), r, true)
	default:
		return ErrUnsafe
	}
	if err != nil {
		return err
	}
	info, e := root.Lstat(filepath.FromSlash(command))
	if e != nil || !info.Mode().IsRegular() || info.Size() < 1 {
		return ErrUnsafe
	}
	return nil
}

// Inventory every regular file, including the lock, executable and transitive
// dependencies. New files, relinks and permission changes invalidate the pin.
type treeStamp struct {
	Digest string `json:"digest"`
	Files  int    `json:"files"`
	Bytes  int64  `json:"bytes"`
}

func tree(ctx context.Context, dir string) (treeStamp, error) {
	var s treeStamp
	files := []string{}
	seen := map[string]bool{}
	root, err := filepath.EvalSymlinks(dir)
	if err != nil || root != dir {
		return s, ErrUnsafe
	}
	err = filepath.WalkDir(dir, func(file string, d fs.DirEntry, e error) error {
		if e != nil {
			return ErrUnsafe
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if file == dir {
			if !d.IsDir() {
				return ErrUnsafe
			}
			return nil
		}
		rel, e := filepath.Rel(dir, file)
		if e != nil {
			return ErrUnsafe
		}
		key, e := relative(filepath.ToSlash(rel))
		if e != nil || len(seen) >= maxFiles || seen[strings.ToLower(key)] {
			return ErrUnsafe
		}
		seen[strings.ToLower(key)] = true
		if d.IsDir() {
			return nil
		}
		info, e := d.Info()
		if e != nil || !info.Mode().IsRegular() || info.Size() > maxPayload || info.Size() > maxExpanded-s.Bytes {
			return ErrUnsafe
		}
		sum, e := digestFile(ctx, file, maxPayload)
		if e != nil {
			return e
		}
		files = append(files, info.Mode().String()+" "+sum+" "+key)
		s.Bytes += info.Size()
		s.Files++
		return nil
	})
	if err != nil {
		return s, err
	}
	if s.Files == 0 {
		return s, ErrUnsafe
	}
	sort.Strings(files)
	s.Digest = hexSum([]byte(strings.Join(files, "\n")))
	return s, nil
}
