//go:build acp_lease_test

package acp

import (
	"testing"
	"time"
)

// Exercise the real minimum lifetime without accelerating the manager clock.
// go test -race -tags acp_lease_test -run TestMCPMinimumLifetime ./pkg/acp
func TestMCPMinimumLifetime(t *testing.T) {
	l := setupMCP(t, PreviewOnly)
	q := l.selectNames(nil, "antigem-status")
	q.Minutes = 1
	l.approve(q)
	grant := l.run.mcp.grants[0]
	l.post(grant, mcpHello(), 200)
	l.post(grant, mcpReady(), 202)
	first := mcpTestMessage(2, "tools/call", mcpObj{"name": "session_status"})
	if l.post(grant, first, 200).Error != nil {
		t.Fatal("access before expiry")
	}
	select {
	case <-grant.ctx.Done():
	case <-time.After(65 * time.Second):
		t.Fatal("grant remained active")
	}
	if time.Now().UnixMilli() < grant.snapshot().Expires || grant.snapshot().Issue != "expired" {
		t.Fatal("unexpected expiry")
	}
	l.post(grant, mcpTestMessage(3, "tools/call", mcpObj{"name": "session_status"}), 403)
	if grant.snapshot().Calls != 1 {
		t.Fatal("late execution")
	}
}
