package security

import (
	"encoding/hex"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestGenerateBearerTokenIs32BytesHex(t *testing.T) {
	tok, err := GenerateBearerToken()
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(tok) != BearerTokenHexLen {
		t.Fatalf("expected length %d, got %d", BearerTokenHexLen, len(tok))
	}
	raw, err := hex.DecodeString(tok)
	if err != nil {
		t.Fatalf("token is not valid hex: %v", err)
	}
	if len(raw) != BearerTokenBytes {
		t.Fatalf("expected %d decoded bytes, got %d", BearerTokenBytes, len(raw))
	}
}

func TestAuthMiddlewareBearerAndFailClosed(t *testing.T) {
	okHandler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	})
	tok, err := GenerateBearerToken()
	if err != nil {
		t.Fatal(err)
	}

	// 1. Fail closed when configured token is empty.
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/projects", nil)
	AuthMiddleware("", okHandler).ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("empty server token must return 401, got %d", rec.Code)
	}

	// 2. Old framed header name alone (with arbitrary value) must be rejected.
	framed := BuildFramedHeader(tok[:12])
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/projects", nil)
	req.Header.Set(framed, "anything")
	AuthMiddleware(tok, okHandler).ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("legacy framed header must be rejected with 401, got %d", rec.Code)
	}

	// 3. Wrong Bearer token must be rejected.
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/projects", nil)
	req.Header.Set("Authorization", "Bearer wrong")
	AuthMiddleware(tok, okHandler).ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("wrong bearer token must return 401, got %d", rec.Code)
	}

	// 4. Valid Bearer token must pass.
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/projects", nil)
	req.Header.Set("Authorization", "Bearer "+tok)
	AuthMiddleware(tok, okHandler).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("valid bearer token must return 200, got %d", rec.Code)
	}

	// 5. Health endpoint stays accessible without upgrade.
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/health", nil)
	AuthMiddleware(tok, okHandler).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("/api/health must return 200, got %d", rec.Code)
	}
}

func TestCheckAllowedOrigin(t *testing.T) {
	cases := []struct {
		origin string
		want   bool
	}{
		{"", true},
		{"http://localhost:3000", true},
		{"https://127.0.0.1:8080", true},
		{"http://[::1]:5173", true},
		{"https://evil.example", false},
		{"http://localhost.evil.example", false},
	}
	for _, tc := range cases {
		req := httptest.NewRequest(http.MethodGet, "/ws", nil)
		if tc.origin != "" {
			req.Header.Set("Origin", tc.origin)
		}
		if got := CheckAllowedOrigin(req); got != tc.want {
			t.Errorf("origin %q: got %v, want %v", tc.origin, got, tc.want)
		}
	}
}
