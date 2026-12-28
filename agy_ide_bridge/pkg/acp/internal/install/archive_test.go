package install

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func archive(t *testing.T, names []string, link bool) []byte {
	t.Helper()
	b := &bytes.Buffer{}
	z := zip.NewWriter(b)
	for _, name := range names {
		h := &zip.FileHeader{Name: name}
		if link {
			h.SetMode(os.ModeSymlink | 0777)
		}
		f, e := z.CreateHeader(h)
		if e != nil {
			t.Fatal(e)
		}
		if _, e = f.Write([]byte("\x7fELFsynthetic")); e != nil {
			t.Fatal(e)
		}
	}
	if e := z.Close(); e != nil {
		t.Fatal(e)
	}
	return b.Bytes()
}

func tgz(t *testing.T, name string, kind byte, size int) []byte {
	t.Helper()
	b := &bytes.Buffer{}
	g := gzip.NewWriter(b)
	z := tar.NewWriter(g)
	h := &tar.Header{Name: name, Mode: 0700, Typeflag: kind, Size: int64(size)}
	if kind == tar.TypeLink || kind == tar.TypeSymlink {
		h.Linkname = "/untrusted"
	}
	if e := z.WriteHeader(h); e != nil {
		t.Fatal(e)
	}
	if size > 0 {
		if _, e := z.Write(make([]byte, size)); e != nil {
			t.Fatal(e)
		}
	}
	if e := z.Close(); e != nil {
		t.Fatal(e)
	}
	if e := g.Close(); e != nil {
		t.Fatal(e)
	}
	return b.Bytes()
}

func TestArchiveBoundaries(t *testing.T) {
	bz, e := base64.StdEncoding.DecodeString("QlpoOTFBWSZTWdAUCIMAAHB/gMqAABBAAOqAAwQAQHMtngCICCAAVDSj0gxMgZGjDUCSSZDQAAAH20RyEGb0IRXzCYaLQQIYGOKpCxkPucIQMhe9QM90jDAeWjSU51rdkaJZPnkRAfi7kinChIaAoEQY")
	if e != nil {
		t.Fatal(e)
	}
	check := func(data []byte, ok bool) {
		t.Helper()
		dir := t.TempDir()
		file := filepath.Join(dir, "payload")
		if os.WriteFile(file, data, 0600) != nil {
			t.Fatal("write")
		}
		folder := filepath.Join(dir, "stage")
		if os.Mkdir(folder, 0700) != nil {
			t.Fatal("mkdir")
		}
		e := extract(t.Context(), file, folder, "./bin/tool", 2<<30)
		if (e == nil) != ok {
			t.Fatalf("length %d expected success %v returned %v", len(data), ok, e)
		}
		if _, e = os.Lstat(filepath.Join(dir, "escape")); !os.IsNotExist(e) {
			t.Fatal("escape")
		}
	}
	check(archive(t, []string{"bin/tool"}, false), true)
	check([]byte("\x7fELFbinary"), true)
	check(tgz(t, "bin/tool", tar.TypeReg, 12), true)
	check(bz, true)
	check([]byte("#!/bin/sh\n"), false)
	for _, n := range []string{"/abs", "../escape", "bin/../tool", `bin\..\escape`, "C:bad", "nul.txt", "bin/tool", "BIN/tool", "bad.", "cafe\u0301"} {
		check(archive(t, []string{"bin/tool", n}, false), false)
	}
	check(archive(t, []string{"bin/tool"}, true), false)
	check(tgz(t, "../escape", tar.TypeReg, 1), false)
	for _, kind := range []byte{tar.TypeSymlink, tar.TypeLink, tar.TypeFifo, tar.TypeChar} {
		check(tgz(t, "bin/tool", kind, 0), false)
	}
	check(tgz(t, "bin/tool", tar.TypeReg, 1<<20), false)
	check(archive(t, []string{"other"}, false), false)
}

func TestBoundedResume(t *testing.T) {
	data := []byte("ABCDEFGHIJ")
	want := hexSum(data)
	file := filepath.Join(t.TempDir(), "download")
	var calls int
	get := func(req *http.Request) (*http.Response, error) {
		calls++
		r := &http.Response{Header: http.Header{}, StatusCode: 200, ContentLength: 10, Body: io.NopCloser(bytes.NewReader(data[:4]))}
		if calls == 1 {
			return r, nil
		}
		if req.Header.Get("Range") != "bytes=4-" {
			t.Fatal("missing range")
		}
		r.StatusCode = 206
		r.Header.Set("Content-Range", "bytes 4-9/10")
		r.ContentLength = 6
		r.Body = io.NopCloser(bytes.NewReader(data[4:]))
		return r, nil
	}
	const target = "https://example.org/asset"
	if e := fetch(t.Context(), get, file, target, want, 2<<30); !errors.Is(e, ErrFetch) {
		t.Fatal(e)
	}
	if e := fetch(t.Context(), get, file, target, want, 2<<30); e != nil {
		t.Fatal(e)
	}
	if e := fetch(t.Context(), get, file, target, want, 2<<30); e != nil || calls != 2 {
		t.Fatal("unneeded fetch", e)
	}
	if e := fetch(t.Context(), get, file, target, "", 2<<30); !errors.Is(e, ErrIntegrity) {
		t.Fatal(e)
	}
	if e := fetch(t.Context(), get, file, target, want, 1); !errors.Is(e, ErrSpace) {
		t.Fatal(e)
	}
	if e := os.WriteFile(file, []byte("ZZZZ"), 0600); e != nil {
		t.Fatal(e)
	}
	if e := fetch(t.Context(), get, file, target, want, 2<<30); !errors.Is(e, ErrIntegrity) {
		t.Fatal("partial mismatch", e)
	}
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if e := fetch(ctx, func(req *http.Request) (*http.Response, error) { return nil, req.Context().Err() }, file, target, want, 2<<30); e == nil {
		t.Fatal("cancel ignored")
	}
}

func TestDownloadDestinations(t *testing.T) {
	for _, urlText := range []string{"http://example.com", "https://secret@other.com", "https://a.local", "file:///tmp", "https://127.0.0.1/", "https://a.com:8443/"} {
		u, e := url.Parse(urlText)
		if e == nil && publicURL(u) {
			t.Fatal("unsafe URL", urlText)
		}
	}
	for _, ip := range []string{"100.64.0.1", "169.254.169.254", "0.0.0.1", "::ffff:127.0.0.1", "192.0.2.1", "fc00::1", "fe80::1", "2001:db8::2", "10.0.0.1"} {
		if publicIP(netip.MustParseAddr(ip)) {
			t.Fatal("private address", ip)
		}
	}
	if !publicIP(netip.MustParseAddr("1.1.1.1")) {
		t.Fatal("global address")
	}
}

func TestResumeMustMatchRequestedOffset(t *testing.T) {
	for _, header := range []string{"", "bytes 2-5/6", "bytes 1-5/7", "bytes 1-5/*"} {
		f := filepath.Join(t.TempDir(), "partial")
		if e := os.WriteFile(f, []byte("a"), 0600); e != nil {
			t.Fatal(e)
		}
		e := fetch(t.Context(), func(*http.Request) (*http.Response, error) {
			return &http.Response{StatusCode: 206, ContentLength: 5, Body: io.NopCloser(strings.NewReader("bcdef")),
				Header: http.Header{"Content-Range": {header}}}, nil
		}, f, "https://x.example/file", hexSum([]byte("abcdef")), 2<<30)
		if !errors.Is(e, ErrFetch) {
			t.Fatal(fmt.Sprintf("bad range %s: %v", header, e))
		}
	}
}
