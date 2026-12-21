package httpapi

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestAPIFailsClosedWhenTokenEmpty(t *testing.T) {
	a := &API{Token: ""}
	req := httptest.NewRequest(http.MethodGet, "/v1/status", nil)
	if a.ok(req) {
		t.Fatal("API must fail closed when Token is empty")
	}
}

func TestAPIRejectsQueryTokenAndAcceptsHeader(t *testing.T) {
	a := &API{Token: "secret-test-token"}

	// Query parameter must no longer be accepted.
	req := httptest.NewRequest(http.MethodGet, "/v1/status?token=secret-test-token", nil)
	if a.ok(req) {
		t.Fatal("URL query token must be rejected")
	}

	// Bearer header must be accepted.
	req = httptest.NewRequest(http.MethodGet, "/v1/status", nil)
	req.Header.Set("Authorization", "Bearer secret-test-token")
	if !a.ok(req) {
		t.Fatal("valid Bearer token must be accepted")
	}

	// X-Netcap-Token header must be accepted.
	req = httptest.NewRequest(http.MethodGet, "/v1/status", nil)
	req.Header.Set("X-Netcap-Token", "secret-test-token")
	if !a.ok(req) {
		t.Fatal("valid X-Netcap-Token must be accepted")
	}
}

func TestPprofDisabledByDefault(t *testing.T) {
	t.Setenv("NETCAP_ENABLE_PPROF", "")
	a := &API{Token: "secret-test-token"}
	h := a.Handler()

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/debug/pprof/", nil)
	req.Header.Set("Authorization", "Bearer secret-test-token")
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("pprof must be disabled (404) by default, got %d", rec.Code)
	}
}
