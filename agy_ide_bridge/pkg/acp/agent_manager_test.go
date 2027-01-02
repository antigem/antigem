package acp

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json/v2"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func managerFixture(t *testing.T) (*Local, string, map[string]string) {
	t.Helper()
	s := NewLocal(t.TempDir(), "fixture", true)
	s.SetMCPEndpoint("127.0.0.1", "8123")
	t.Cleanup(func() { _ = s.Close() })
	key := "agm1_" + strings.Repeat("a", 64)
	hash := sha256.Sum256([]byte(key))
	grants := map[string]string{"codex": hex.EncodeToString(hash[:])}
	if _, err := s.assistant.exchange(t.Context(), managerExchange{Register: true, Grants: grants}); err != nil {
		t.Fatal(err)
	}
	return s, key, grants
}

func TestAgentManagerRevokesOutstandingExchange(t *testing.T) {
	s, key, grants := managerFixture(t)
	ctx, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	if _, err := s.assistant.exchange(ctx, managerExchange{Register: true, Grants: map[string]string{
		"codex": grants["codex"], "claude": grants["codex"],
	}}); err != ErrDenied {
		t.Fatal("one key must not represent two presets")
	}
	result := make(chan []byte, 1)
	go func() {
		w := httptest.NewRecorder()
		r := managerRequest(key, "tools/call", `{"name":"agent_manager_inspect"}`).WithContext(ctx)
		s.ServeAgentManager(w, r)
		result <- w.Body.Bytes()
	}()
	pending, err := s.assistant.exchange(ctx, managerExchange{Grants: grants})
	call, ok := pending.(*managerCall)
	if err != nil || !ok {
		t.Fatal("expected an active call")
	}
	if _, err := s.assistant.exchange(ctx, managerExchange{Grants: map[string]string{}}); err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(<-result, []byte("revoked")) {
		t.Fatal("outstanding call did not stop on revocation")
	}
	if _, err := s.assistant.exchange(ctx, managerExchange{Ticket: call.Ticket, Result: encode(struct{}{})}); err != ErrStale {
		t.Fatal("late response accepted for revoked caller")
	}
}

func managerRequest(key, method, params string) *http.Request {
	body := `{"jsonrpc":"2.0","id":1,"method":"` + method + `","params":` + params + `}`
	r := httptest.NewRequest(http.MethodPost, "http://127.0.0.1:8123"+AgentManagerPath, strings.NewReader(body))
	r.RemoteAddr = "127.0.0.1:41234"
	r.Header.Set("Authorization", "Bearer "+key)
	return r
}

func TestAgentManagerAuthorization(t *testing.T) {
	s, key, _ := managerFixture(t)
	for _, change := range []func(*http.Request){
		func(r *http.Request) { r.Header.Del("Authorization") },
		func(r *http.Request) { r.Header.Set("Authorization", "Bearer unrelated") },
		func(r *http.Request) { r.Header.Add("Authorization", "Bearer "+key) },
		func(r *http.Request) { r.Header.Set("Origin", "https://example.invalid") },
		func(r *http.Request) { r.Header.Set("X-Forwarded-For", "127.0.0.1") },
		func(r *http.Request) { r.RemoteAddr = "192.0.2.1:1234" },
		func(r *http.Request) { r.Host = "example.invalid" },
		func(r *http.Request) { r.URL.RawQuery = "token=ignored" },
		func(r *http.Request) { r.URL.Path = mcpPath },
	} {
		r := managerRequest(key, "tools/list", "{}")
		change(r)
		w := httptest.NewRecorder()
		s.ServeAgentManager(w, r)
		if w.Code != http.StatusUnauthorized && w.Code != http.StatusForbidden {
			t.Fatalf("unexpected HTTP status %d", w.Code)
		}
	}
	if _, err := s.operate(t.Context(), "manager_exchange", localRequest{Assistant: &managerExchange{Grants: map[string]string{}}}); err != ErrDenied {
		t.Fatal("exchange must require operator approval")
	}
	s.assistant.expires = time.Now().Add(-time.Minute)
	w := httptest.NewRecorder()
	s.ServeAgentManager(w, managerRequest(key, "tools/list", "{}"))
	if w.Code != http.StatusUnauthorized {
		t.Fatal("controller lease did not expire")
	}
}

func TestAgentManagerSkillAndCapabilities(t *testing.T) {
	s, key, _ := managerFixture(t)
	for _, tc := range []struct{ method, args, want string }{
		{"initialize", `{"protocolVersion":"2025-06-18"}`, "agent_manager_guide"},
		{"tools/list", "{}", "agent_manager_request"},
		{"resources/list", "{}", skillURI},
		{"resources/read", `{"uri":"` + skillURI + `"}`, "antigem-agent-manager"},
		{"tools/call", `{"name":"agent_manager_guide"}`, "agent_manager_inspect"},
		{"tools/call", `{"name":"manager_exchange"}`, "Invalid parameters"},
		{"tools/call", `{"name":"install_activate"}`, "Invalid parameters"},
		{"resources/read", `{"uri":"file:///test"}`, "Invalid parameters"},
	} {
		w := httptest.NewRecorder()
		s.ServeAgentManager(w, managerRequest(key, tc.method, tc.args))
		if w.Code != http.StatusOK || !strings.Contains(w.Body.String(), tc.want) ||
			strings.Contains(w.Body.String(), key) || !validJSON(w.Body.Bytes()) {
			t.Fatalf("unexpected response to %s", tc.method)
		}
	}
}

func TestAgentManagerProposalIsNotAnApproval(t *testing.T) {
	s, key, grants := managerFixture(t)
	ctx, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	r := managerRequest(key, "tools/call", `{"name":"agent_manager_request","arguments":{"action":"test","profile":"sample"}}`).WithContext(ctx)
	w := httptest.NewRecorder()
	done := make(chan struct{})
	go func() {
		defer close(done)
		s.ServeAgentManager(w, r)
	}()
	got, err := s.assistant.exchange(ctx, managerExchange{Grants: grants})
	call, ok := got.(*managerCall)
	if err != nil || !ok || call.Caller != "codex" || call.Tool != "agent_manager_request" ||
		!bytes.Contains(call.Args, []byte("sample")) {
		t.Fatal("missing proposal")
	}
	result := managerExchange{Ticket: call.Ticket, Result: encode(map[string]string{"state": "review"})}
	if _, err := s.assistant.exchange(ctx, result); err != nil {
		t.Fatal(err)
	}
	<-done
	var response frame
	if w.Code != http.StatusOK || json.Unmarshal(w.Body.Bytes(), &response) != nil || !bytes.Contains(response.Result, []byte("review")) {
		t.Fatal("response did not describe the pending review")
	}
	if _, err := s.assistant.exchange(ctx, result); err != ErrStale {
		t.Fatal("exchange ticket was reusable")
	}
	if _, err := s.assistant.exchange(ctx, managerExchange{Grants: map[string]string{}}); err != nil {
		t.Fatal(err)
	}
	if caller, _ := s.assistant.identify(key); caller != "" {
		t.Fatal("revoked caller retained access")
	}
}
