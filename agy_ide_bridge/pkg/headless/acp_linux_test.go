//go:build linux && !android

package headless

import (
	"bufio"
	"fmt"
	"net"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"gemini-server/pkg/acp"
	"gemini-server/pkg/devicelink"
	"gemini-server/pkg/security"
)

func TestMain(m *testing.M) {
	if len(os.Args) == 1 && filepath.Base(os.Args[0]) == "agent-fixture" {
		os.Exit(acp.Fixture(os.Stdin, os.Stdout))
	}
	os.Exit(m.Run())
}
func TestHeadlessACPPrivateConsole(t *testing.T) {
	args := fixture(t)
	home := os.Getenv("HOME")
	bin := home + "/agent-fixture"
	raw, e := os.ReadFile(os.Args[0])
	if e != nil || os.WriteFile(bin, raw, 0700) != nil {
		t.Fatal("test binary")
	}
	args[len(args)-1] = "--headless-agents=acp"
	args = append(args, "--headless-root=rw:"+home+"/work")
	if _, _, e := devicelink.Parse(args, "", ""); e == nil {
		t.Fatal("implicit program")
	}
	o, _, e := devicelink.Parse(append(args, "--acp-bin="+bin), "", "")
	if e != nil {
		t.Fatal(e)
	}
	cfg, e := settings(o)
	if e != nil {
		t.Fatal(e)
	}
	link, e := devicelink.Start(t.Context(), o)
	if e != nil {
		t.Fatal(e)
	}
	defer link.Close()
	s := &service{link: link, opts: o, bins: map[string]string{}}
	token := "123456789abc"
	handler := s.routes(cfg, token)
	if s.operator == nil {
		t.Fatal("operator unavailable")
	}
	defer s.operator.Close()
	if e = link.ServeAdmin(s.inspect); e != nil {
		t.Fatal(e)
	}
	for _, path := range []string{"/api/acp/inspect", "/api/acp/profile_start", "/api/acp/mcp", "/api/term/list"} {
		q := httptest.NewRequest("POST", path, nil)
		q.Header.Set(security.BuildFramedHeader(token), "true")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, q)
		if w.Code != 404 {
			t.Fatal("operator exposed on private HTTP", path, w.Code)
		}
	}
	conn, e := net.DialTimeout("unix", filepath.Join(o.State, o.Profile+".admin"), time.Second)
	if e != nil {
		t.Fatal(e)
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(10 * time.Second))
	scanner := bufio.NewScanner(conn)
	until := func(text string) string {
		t.Helper()
		for scanner.Scan() {
			line := scanner.Text()
			if strings.Contains(line, text) {
				return line
			}
		}
		t.Fatalf("operator did not emit %q: %v", text, scanner.Err())
		return ""
	}
	until("Local device name")
	fmt.Fprintln(conn, "Test owner\nacp review 1 1")
	plan := until("Review ID")
	key := strings.TrimSuffix(strings.TrimSpace(strings.Split(plan, "Review ID")[1]), ".")
	if key == "" {
		t.Fatal("no reviewed target")
	}
	fmt.Fprintf(conn, "acp start %s\n", key)
	until("No peer access granted")
	fmt.Fprintln(conn, "acp share 1 read write\nservices")
	until("chat.read 1")
	until("chat.write 1")
	fmt.Fprintln(conn, "acp withdraw\nacp stop\nacp status\nquit")
	until("ACP operation unavailable")
}
