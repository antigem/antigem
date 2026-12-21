package handlers

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"gemini-server/pkg/config"
)

func TestFsResolveCheckedBlocksOutsideRootsAndSymlinkEscape(t *testing.T) {
	home := t.TempDir()
	outside := t.TempDir()
	t.Setenv("HOME", home)
	h := &Handler{Cfg: &config.Config{HomeDir: home, WorkspaceDir: home, ProjectsBaseDir: home}}

	insideFile := filepath.Join(home, "ok.txt")
	if err := os.WriteFile(insideFile, []byte("ok"), 0644); err != nil {
		t.Fatal(err)
	}
	if _, err := fsResolveChecked(h, insideFile); err != nil {
		t.Fatalf("expected inside path to be allowed, got: %v", err)
	}

	if _, err := fsResolveChecked(h, "/etc/passwd"); err == nil {
		t.Fatal("expected /etc/passwd to be rejected")
	}

	escapeLink := filepath.Join(home, "escape")
	if err := os.Symlink(outside, escapeLink); err != nil {
		t.Skipf("symlinks unavailable: %v", err)
	}
	if _, err := fsResolveChecked(h, escapeLink); err == nil {
		t.Fatal("expected symlink pointing outside allowed roots to be rejected")
	}
}

func TestFsChmodRejectsSpecialBitsAndOutsidePaths(t *testing.T) {
	t.Setenv("ANTIGEM_FS_SANDBOX", "1") // sandbox is opt-in; special bits are always rejected
	home := t.TempDir()
	t.Setenv("HOME", home)
	h := &Handler{Cfg: &config.Config{HomeDir: home, WorkspaceDir: home, ProjectsBaseDir: home}}

	f := filepath.Join(home, "sample.sh")
	if err := os.WriteFile(f, []byte("#!/bin/sh\n"), 0644); err != nil {
		t.Fatal(err)
	}

	// Reject SUID/SGID/sticky bits.
	for _, badMode := range []string{"4755", "2755", "1777"} {
		body := `{"path":"` + f + `","mode":"` + badMode + `"}`
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodPost, "/api/fs/chmod", bytes.NewBufferString(body))
		h.FsChmodHandler(rec, req)
		if rec.Code != http.StatusBadRequest {
			t.Fatalf("mode %s must return 400, got %d (%s)", badMode, rec.Code, rec.Body.String())
		}
	}

	// Reject path outside allowed roots.
	outside := filepath.Join(t.TempDir(), "other.txt")
	_ = os.WriteFile(outside, []byte("x"), 0644)
	body := `{"path":"` + outside + `","mode":"644"}`
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/fs/chmod", bytes.NewBufferString(body))
	h.FsChmodHandler(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("outside path must return 403, got %d", rec.Code)
	}

	// Allow safe mode within allowed root.
	body = `{"path":"` + f + `","mode":"755"}`
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodPost, "/api/fs/chmod", bytes.NewBufferString(body))
	h.FsChmodHandler(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("valid chmod must return 200, got %d (%s)", rec.Code, rec.Body.String())
	}
}
