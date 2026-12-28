package acp

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"
)

func runAccountPeer() int {
	if len(os.Args) > 2 {
		if len(os.Args) != 3 || os.Args[2] != "--terminal-login" || os.Getenv("LOGIN_DELTA") != "interactive" {
			return 18
		}
		fmt.Print("\x1b[31mPrivate login\x1b[0m\r\n")
		if os.Getenv("LOGIN_FAIL") == "true" {
			return 7
		}
		b, _ := bufio.NewReader(os.Stdin).ReadString('\n')
		if strings.TrimSpace(b) != "yes" {
			return 9
		}
		return 0
	}
	type object = map[string]any
	reader := bufio.NewReader(os.Stdin)
	send := func(f frame) { f.RPC = "2.0"; fmt.Println(string(encode(f))) }
	agentLogin, logout := "authenticate", "logout"
	v := 1
	status := AuthStatus{State: "unauthenticated"}
	var parent jsontext.Value
	loginSucceeded := func(id jsontext.Value) {
		status = AuthStatus{State: "authenticated", Accounts: []Account{{Label: "Test user", Name: "Casey", Active: true, Email: "PRIVATE@example.invalid"}}}
		send(frame{Method: "auth/status_update", Params: encode(status)})
		send(frame{ID: id, Result: encode(object{})})
	}
	for {
		raw, e := readFrame(reader, 4<<20)
		if e != nil {
			return 0
		}
		var msg frame
		if json.Unmarshal(raw, &msg) != nil {
			return 6
		}
		reply := func(value any) { send(frame{ID: msg.ID, Result: encode(value)}) }
		switch msg.Method {
		case "initialize":
			var req struct {
				Version int `json:"protocolVersion"`
			}
			if json.Unmarshal(msg.Params, &req) != nil {
				return 4
			}
			v = req.Version
			caps, key, info := "agentCapabilities", "id", "agentInfo"
			auth := object{"status": object{}, "logout": object{}}
			var env any = object{"LOGIN_DELTA": "interactive"}
			if v == 2 {
				agentLogin, logout = "auth/login", "auth/logout"
				caps, key, info = "capabilities", "methodId", "info"
				delete(auth, "logout")
				env = []object{{"name": "LOGIN_DELTA", "value": "interactive"}}
			}
			direct := object{key: "direct", "name": "Example login"}
			if v == 2 {
				direct["type"] = "agent"
			}
			reply(object{"protocolVersion": v, info: object{"name": "Account lab", "version": "1"}, caps: object{"session": object{}, "auth": auth},
				"authMethods": []object{direct, {key: "browser", "type": "agent", "name": "Use a browser"},
					{key: "terminal", "type": "terminal", "name": "Use a terminal", "args": []string{"--terminal-login"}, "env": env},
					{key: "future", "type": "_device", "name": "For a future client"}}})
		case "auth/status":
			reply(status)
		case logout:
			status = AuthStatus{State: "unauthenticated"}
			send(frame{Method: "auth/status_update", Params: encode(status)})
			reply(object{})
		case agentLogin:
			var req struct {
				ID string `json:"methodId"`
			}
			if json.Unmarshal(msg.Params, &req) != nil {
				return 5
			}
			switch req.ID {
			case "direct":
				loginSucceeded(msg.ID)
			case "browser":
				parent = msg.ID
				send(frame{Method: "elicitation/create", ID: encode(101), Params: encode(object{"requestId": msg.ID, "mode": "url", "elicitationId": "login-page",
					"message": "Check this sign-in", "url": "https://agent.example.org/login?challenge=URL_CANARY"})})
			default:
				return 7
			}
		case "":
			if parent == nil {
				continue
			}
			if bytes.Contains(msg.Result, []byte("accept")) {
				send(frame{Method: "elicitation/complete", Params: encode(object{"elicitationId": "login-page"})})
				loginSucceeded(parent)
			} else {
				send(rpcError(parent, -32800))
			}
			parent = nil
		case "session/new":
			if status.State != "authenticated" {
				send(rpcError(msg.ID, -32000))
				continue
			}
			reply(object{"sessionId": "private-session"})
		case "session/prompt":
			if v == 2 {
				reply(object{"messageId": "inserted-once"})
			}
			status = AuthStatus{State: "unauthenticated"}
			send(frame{Method: "auth/status_update", Params: encode(status)})
			if v == 1 {
				send(rpcError(msg.ID, -32000))
			}
		case "$/cancel_request":
			parent = nil
		default:
			if msg.ID != nil {
				send(rpcError(msg.ID, -32601))
			}
		}
	}
}

func authHarness(t *testing.T, pref Preference, terminalFail bool) (*hostLab, Viewer, AccountView) {
	t.Helper()
	l := host(t)
	l.spec.Args = []string{"--acp-auth-peer"}
	l.spec.Env["LOGIN_DELTA"] = "before"
	if terminalFail {
		l.spec.Env["LOGIN_FAIL"] = "true"
	}
	l.spec.Features = ClientFeatures{TerminalLogin: true, URLs: true}
	l.spec.Preference = pref
	l.a.Purpose = "chat"
	v := l.start()
	view, pending, e := l.m.initialAccount(t.Context(), v, l.a)
	if e != nil || !pending || view.State != "unauthenticated" || len(view.Methods) != 4 || !view.CanLogout {
		t.Fatalf("handshake %v:%v", view, e)
	}
	return l, v, view
}

func TestAccountsAndRevocation(t *testing.T) {
	for _, p := range []Preference{Stable, PreviewOnly} {
		l, v, view := authHarness(t, p, false)
		m := l.m
		ctx := t.Context()
		if !errors.Is(m.bindAccount(v, "local", view.Epoch), ErrAccount) {
			t.Fatal("unconfirmed account")
		}
		for _, id := range []string{"terminal", "future", "unknown"} {
			if _, err := m.authRPC(ctx, v, "local", "account_login", id, view.Epoch); !errors.Is(err, ErrDenied) {
				t.Fatal("unsupported login", id, err)
			}
		}
		ok, e := m.authRPC(ctx, v, "local", "account_login", "direct", view.Epoch)
		if e != nil || len(ok.Accounts) != 1 || ok.State != "authenticated" {
			t.Fatal("login", e)
		}
		if !errors.Is(m.bindAccount(v, "local", view.Epoch), ErrAccount) {
			t.Fatal("stale scope")
		}
		if _, e = m.accountSession(ctx, v, l.a, ok.Epoch); e != nil {
			t.Fatal("open", e)
		}
		if _, e = m.accountSession(ctx, v, l.a, ok.Epoch); e == nil {
			t.Fatal("second attachment")
		}
		end := make(chan error, 2)
		for range 2 {
			go func() { _, err := m.authRPC(ctx, v, "local", "account_logout", "", ok.Epoch); end <- err }()
		}
		a, b := <-end, <-end
		if (a == nil) == (b == nil) {
			t.Fatal("concurrent logout", a, b)
		}
		after, e := m.accountView(v, "local")
		if e != nil || !after.Blocked || len(after.Accounts) != 0 || after.State != "unauthenticated" {
			t.Fatal("snapshot", e)
		}
		if !errors.Is(m.submit(v, "local", "late", "text"), ErrAccount) {
			t.Fatal("sent after logout")
		}
		r, e := m.accountOwner(v, "local")
		if e != nil {
			t.Fatal(e)
		}
		c := r.process.conn
		c.mu.Lock()
		data := encode(c.log.events)
		c.mu.Unlock()
		if bytes.Contains(data, []byte("PRIVATE@")) {
			t.Fatal("account data in replay")
		}
	}
}

func waitAccount(t *testing.T, m *Manager, v Viewer, f func(AccountView) bool) AccountView {
	t.Helper()
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	for {
		s, e := m.accountView(v, "local")
		if e != nil {
			t.Fatal(e)
		}
		if f(s) {
			return s
		}
		select {
		case <-ctx.Done():
			t.Fatal("status timeout", s.State, s.Busy)
		case <-time.After(5 * time.Millisecond):
		}
	}
}

func TestLoginBrowserScope(t *testing.T) {
	for _, p := range []Preference{Stable, PreviewOnly} {
		l, v, view := authHarness(t, p, false)
		result := make(chan error, 1)
		go func() {
			_, e := l.m.authRPC(t.Context(), v, "local", "account_login", "browser", view.Epoch)
			result <- e
		}()
		pending := waitAccount(t, l.m, v, func(s AccountView) bool { return s.Browser != nil })
		r, e := l.m.accountOwner(v, "local")
		if e != nil {
			t.Fatal(e)
		}
		c := r.process.conn
		if bytes.Contains(encode(c.Snapshot()), []byte("URL_CANARY")) {
			t.Fatal("URL retained in replay")
		}
		ticket := pending.Browser.Ticket
		if _, e = c.browserDecision(ticket, "accept"); !errors.Is(e, ErrDenied) {
			t.Fatal("missing approval")
		}
		if _, e = c.browserDecision(ticket, "open"); e != nil {
			t.Fatal(e)
		}
		if _, e = c.browserDecision(ticket, "open"); !errors.Is(e, ErrStale) {
			t.Fatal("duplicate open")
		}
		if _, e = c.browserDecision(ticket, "accept"); e != nil {
			t.Fatal(e)
		}
		if err := <-result; err != nil {
			t.Fatal(err)
		}
		if _, e = c.browserDecision(ticket, "accept"); !errors.Is(e, ErrStale) {
			t.Fatal("late click")
		}
	}
}

func TestTerminalLoginSeparateProcess(t *testing.T) {
	for _, fail := range []bool{false, true} {
		p := Stable
		if fail {
			p = PreviewOnly
		}
		l, v, view := authHarness(t, p, fail)
		plan, e := l.m.reviewTerminal(v, "local", "terminal", view.Epoch)
		if e != nil || len(plan.Changed) != 1 || plan.Changed[0] != "LOGIN_DELTA" || len(plan.Args) != 2 || plan.Args[1] != "--terminal-login" {
			t.Fatal("delta", e)
		}
		if bytes.Contains(encode(plan), []byte("interactive")) {
			t.Fatal("secret login environment in review")
		}
		if e := l.m.startTerminal(v, "local", "bad"); !errors.Is(e, ErrStale) {
			t.Fatal("wrong review")
		}
		plan, e = l.m.reviewTerminal(v, "local", "terminal", view.Epoch)
		if e != nil {
			t.Fatal(e)
		}
		if e := l.m.startTerminal(v, "local", plan.ID); e != nil {
			t.Fatal(e)
		}
		if !fail {
			screen := waitAccount(t, l.m, v, func(s AccountView) bool {
				return s.Terminal != nil && strings.Contains(s.Terminal.Output, "Private login")
			})
			if strings.Contains(screen.Terminal.Output, "\x1b") {
				t.Fatal("control code leak")
			}
			if e := l.m.writeTerminal(v, "local", "yes\n"); e != nil {
				t.Fatal(e)
			}
		}
		ended := waitAccount(t, l.m, v, func(s AccountView) bool { return !s.Busy && s.Terminal != nil && s.Terminal.Exit != nil })
		if fail && *ended.Terminal.Exit != 7 || !fail && (*ended.Terminal.Exit != 0 || !ended.Blocked) {
			t.Fatal("terminal exit")
		}
		r, e := l.m.accountOwner(v, "local")
		if e != nil {
			t.Fatal(e)
		}
		if bytes.Contains(encode(r.process.conn.Snapshot()), []byte("Private login")) {
			t.Fatal("terminal in chat")
		}
		if r.profile.spec.Env["LOGIN_DELTA"] != "before" {
			t.Fatal("override persisted")
		}
	}
}

func TestAuthExpiryDoesNotResendInsertedWork(t *testing.T) {
	l, v, view := authHarness(t, PreviewOnly, false)
	ctx := t.Context()
	account, e := l.m.authRPC(ctx, v, "local", "account_login", "direct", view.Epoch)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = l.m.accountSession(ctx, v, l.a, account.Epoch); e != nil {
		t.Fatal(e)
	}
	if e = l.m.submit(v, "local", "nonce", "one"); e != nil {
		t.Fatal(e)
	}
	waitAccount(t, l.m, v, func(v AccountView) bool { return v.Blocked })
	if _, e = l.m.Attach(v.Binding, "local"); !errors.Is(e, ErrAccount) {
		t.Fatal("reattach after expiry", e)
	}
	if e = l.m.submit(v, "local", "nonce", "one"); !errors.Is(e, ErrAccount) {
		t.Fatal("resubmitted")
	}
	r, e := l.m.accountOwner(v, "local")
	if e != nil {
		t.Fatal(e)
	}
	c := r.process.conn
	c.mu.Lock()
	defer c.mu.Unlock()
	count := 0
	for _, e := range c.log.events {
		if e.Kind == "inserted" {
			count++
		}
	}
	if count != 1 {
		t.Fatal("duplicate insertion")
	}
}

func TestBadAuthDescriptorsAndURLScopes(t *testing.T) {
	for _, raw := range []string{`[{"methodId":"m","name":"Legacy"}]`, `[{"methodId":"m","type":"agent","name":"a"},{"methodId":"m","type":"agent","name":"b"}]`,
		`[{"methodId":"m","name":"t","type":"terminal","env":{"BAD":"map"}}]`} {
		if _, e := authMethods(Peer{Version: 2, AuthMethods: jsontext.Value(raw)}); e == nil {
			t.Fatal("invalid v2 descriptor accepted")
		}
	}
	c := Conn{peer: Peer{Version: 2}, wait: map[string]*request{"sask": {started: true, method: "auth/login"}}}
	for _, u := range []string{"http://other.example", "file:///tmp", "https://user@other.example", "https://a.example/signin?access_token=bad", "https://127.0.0.1/example", "https://xn--bad.example"} {
		if _, e := c.browserRequest(encode(map[string]any{"mode": "url", "url": u, "message": "url", "requestId": "ask", "elicitationId": "one"}), "ticket"); e == nil {
			t.Fatal("bad URL")
		}
	}
	if _, e := c.browserRequest(encode(map[string]any{"mode": "url", "url": "https://agent.example", "requestId": 1, "message": "go", "elicitationId": "id"}), "ticket"); e == nil {
		t.Fatal("unbound request")
	}
}

func TestAccountVaultFences(t *testing.T) {
	var vault profileService
	if e := vault.bind(&profileSecret{Profile: "one", Account: "red", Alias: "slot", Value: "ONLY-RED"}); e != nil {
		t.Fatal(e)
	}
	for _, key := range [][2]string{{"two", "red"}, {"one", "blue"}} {
		if _, _, ok := vault.getSecret(key[0], key[1], "slot"); ok {
			t.Fatal("incorrect scope")
		}
	}
	vault.clear()
	if _, _, ok := vault.getSecret("one", "red", "slot"); ok {
		t.Fatal("vault retained credential after close")
	}
	if e := vault.bind(&profileSecret{Profile: "one", Account: "red", Alias: "slot", Value: "new"}); !errors.Is(e, ErrDenied) {
		t.Fatal("locked vault", e)
	}
}

func TestTerminalCancellationAndCaseSafety(t *testing.T) {
	l, v, view := authHarness(t, Stable, false)
	d, e := l.m.reviewTerminal(v, "local", "terminal", view.Epoch)
	if e != nil {
		t.Fatal(e)
	}
	if err := l.m.startTerminal(v, "local", d.ID); err != nil {
		t.Fatal(err)
	}
	waitAccount(t, l.m, v, func(s AccountView) bool {
		return s.Terminal != nil && strings.Contains(s.Terminal.Output, "Private login")
	})
	if _, e = l.m.authRPC(t.Context(), v, "local", "account_cancel", "", view.Epoch); e != nil {
		t.Fatal(e)
	}
	ended := waitAccount(t, l.m, v, func(s AccountView) bool { return !s.Busy && s.Terminal != nil && s.Terminal.Exit != nil })
	if !ended.Terminal.Cancelled || ended.Terminal.Output != "" {
		t.Fatal("cancel capture")
	}
	if _, _, _, e = terminalDelta(plan{}, AuthMethod{Type: "terminal", env: map[string]string{"Path": "a", "PATH": "b"}}, true); e == nil {
		t.Fatal("ambiguous Windows keys")
	}
}
