package acp

import (
	"context"
	"encoding/json/jsontext"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

func TestProfileExampleAcrossTargets(t *testing.T) {
	seen := map[string]bool{}
	for _, target := range []string{"windows", "linux", "darwin", "android", "termux", "chroot"} {
		for _, account := range []string{"red", "blue"} {
			for _, project := range []string{"Review A", "Review B"} {
				prefix, home, path := "/workspace/", "/home/user", ":"
				if target == "windows" {
					prefix, home, path = `C:\workspace\`, `C:\Users\User`, ";"
				}
				dir := prefix + project
				host := profileHost{OS: target, CPU: "arm64", Home: home, Host: "host-1",
					Environment: func(k string) (string, bool) {
						if k != "LANG" {
							t.Fatal("implicit environment probe")
						}
						return "en", true
					},
					Secret: func(p, a, k string) (string, string, bool) {
						if p != "review" || a != account || k != "review-account" {
							t.Fatal("cross-account secret")
						}
						return "SYNTHETIC_CANARY_" + a, "v1", true
					}}
				doc := map[string]any{
					"formatVersion": 1, "label": "Reviewer", "account": account, "enabled": false,
					"protocol":  map[string]any{"preferred": 2, "allowed": []int{2, 1}},
					"program":   "${runtime.home}${file.separator}tools${file.separator}example-agent.exe",
					"cwd":       "${workspace.path}",
					"variables": map[string]string{"style": "normal"},
					"args":      []string{"acp", "--style", "${var.style}", "--label", "Review A", "--tag", "ui", "--tag", "api"},
					"environment": map[string]any{
						"inherit": []string{"LANG"}, "set": map[string]string{"PROJECT_ROOT": "${workspace.path}", "OPTIONAL_NOTE": "", "EXTRA": "a=b=c"},
						"secretRefs": map[string]string{"EXAMPLE_TOKEN": "review-account"}, "unset": []string{"DEBUG"},
						"paths": map[string][]string{"PATH": {"one", "two"}},
					},
					"mcpServers": []any{}, "options": []any{map[string]any{"configId": "example-effort", "choice": "high", "required": true}},
					"registry": map[string]any{"environment": map[string]any{"set": map[string]string{"DEBUG": "1"}}, "policies": map[string]bool{"files": true}},
					"template": map[string]any{"variables": map[string]string{"style": "none"}},
					"presets":  map[string]any{prefix + "Review A": map[string]any{"variables": map[string]string{"style": "strict"}, "policies": map[string]bool{"terminal": true}}},
					"session":  map[string]any{"model": "task"},
					"policies": map[string]bool{"terminal": false},
				}
				in := ProfileInput{ID: "review", Revision: 4, Document: encode(doc), Project: dir}
				report, spec, err := resolveProfile(host, in)
				if err != nil || len(report.Issues) > 0 {
					t.Fatalf("%s %v %v", target, report.Issues, err)
				}
				next, _, _ := resolveProfile(host, in)
				if report.Fingerprint == "" || seen[report.Fingerprint] || report.Fingerprint != next.Fingerprint {
					t.Fatal("review identity")
				}
				seen[report.Fingerprint] = true
				want := "normal"
				if project == "Review A" {
					want = "strict"
				}
				if spec.Preference != PreferPreview || spec.Workspace != dir || !slices.Equal(spec.Args, []string{"acp", "--style", want, "--label", "Review A", "--tag", "ui", "--tag", "api"}) {
					t.Fatal("lost argv boundaries")
				}
				if v, ok := spec.Env["OPTIONAL_NOTE"]; !ok || v != "" {
					t.Fatal("empty lost")
				}
				if _, ok := spec.Env["DEBUG"]; ok || spec.Env["PATH"] != "one"+path+"two" || spec.Env["PROJECT_ROOT"] != dir || spec.Env["LANG"] != "en" || spec.Env["EXTRA"] != "a=b=c" {
					t.Fatal("environment")
				}
				if spec.Env["EXAMPLE_TOKEN"] != "SYNTHETIC_CANARY_"+account || strings.Contains(string(encode(report)), "SYNTHETIC_CANARY") {
					t.Fatal("secret boundary")
				}
				if report.Policies["terminal"] || report.Policies["files"] || report.Model != "task" || !report.Options[0].Required {
					t.Fatal("policy or option")
				}
			}
		}
	}
	if len(seen) != 24 {
		t.Fatal(len(seen))
	}
}

func TestProfileLiteralAndOrderedEdits(t *testing.T) {
	h := profileHost{OS: "linux", CPU: "amd64", Host: "home"}
	q := ProfileInput{ID: "id", Revision: 1, Project: "/tmp/p", Document: jsontext.Value(`{"formatVersion":1,"program":"/bin/p","label":"hello","args":["a","b","c"],"variables":{"x":"${var.missing:-note}"},"session":{"prependArgs":[""],"replaceArgs":{"2":"${var.x}"}}}`),
		Once: jsontext.Value(`{"appendArgs":["${input.text}","$${var.x}","'","東京","--","$(ignored)"]}`), Inputs: map[string]string{"text": "${env.DO_NOT_LOOK_UP}"}}
	report, spec, e := resolveProfile(h, q)
	if e != nil || len(report.Issues) != 0 || !slices.Equal(spec.Args, []string{"", "a", "note", "c", "${env.DO_NOT_LOOK_UP}", "${var.x}", "'", "東京", "--", "$(ignored)"}) {
		t.Fatalf("%v %#v %v", e, spec.Args, report.Issues)
	}
	if report.Origins["args.0"] != "session" || report.Origins["args.1"] != "profile" || report.Origins["args.4"] != "once" {
		t.Fatal(report.Origins)
	}
	if quoteToken("a'b", false) != `'a'\''b'` || quoteToken(`a"b\`, true) != `"a\"b\\"` || quoteToken("", true) != `""` {
		t.Fatal("quote")
	}
	q.Once = encode(map[string]any{"literal": true, "args": []string{"${env.NAME}", "$$"}})
	_, s, e := resolveProfile(h, q)
	if e != nil || !slices.Equal(s.Args, []string{"${env.NAME}", "$$"}) {
		t.Fatal("literal")
	}
}

func TestProfileRejectsAmbiguityAndLeaks(t *testing.T) {
	for _, tc := range []struct{ extra, code string }{
		{`"variables":{"a":"${var.b}","b":"${var.a}"}`, "cycle"},
		{`"args":["${env.UNSELECTED}"]`, "missing"},
		{`"environment":{"set":{"Path":"x","PATH":"y"}}`, "duplicate"},
		{`"environment":{"inherit":["PATH"],"unset":["Path"]}`, "duplicate"},
		{`"environment":{"set":{"bad name":"x"}}`, "invalid_name"},
		{`"environment":{"secretRefs":{"TOKEN":"slot"}}`, "missing_secret"},
		{`"environment":{"set":{"TOKEN":"CANARY_99"}}`, "use_secret_reference"},
		{`"environment":{"secretRefs":{"KEY":"slot"}},"args":["${env.KEY}"]`, "secret_interpolation"},
		{`"args":["--api-key","CANARY_99"]`, "use_secret_reference"},
		{`"args":["\u0000"]`, "invalid_text"},
		{`"args":["${var.a"]`, "bad_reference"},
		{`"timeouts":{"initialize":9999}`, "outside_host_limit"},
		{`"protocol":{"preferred":3,"allowed":[3]}`, "unsupported"},
		{`"options":[{"configId":"x","value":false},{"configId":"x","choice":"y"}]`, "invalid_choice"},
		{`"args":["` + strings.Repeat("x", 32768) + `"]`, "command_too_long"},
	} {
		q := ProfileInput{ID: "x", Revision: 1, Project: `C:\p`, Document: jsontext.Value(`{"formatVersion":1,"label":"l","program":"C:\\a.exe",` + tc.extra + "}")}
		rep, spec, err := resolveProfile(profileHost{OS: "windows"}, q)
		if err != nil || spec.Program != "" || rep.Fingerprint != "" || strings.Contains(string(encode(rep)), "CANARY_99") {
			t.Fatalf("failed to quarantine %s: %v", tc.code, err)
		}
		if !slices.ContainsFunc(rep.Issues, func(i profileIssue) bool { return i.Code == tc.code }) {
			t.Fatalf("missing %s in %v", tc.code, rep.Issues)
		}
		if tc.code == "cycle" && len(rep.Issues[0].Chain) < 3 {
			t.Fatal("cycle chain lost")
		}
	}
	for _, d := range []string{`{"formatVersion":2,"label":"l"}`, `{"formatVersion":1,"label":"a","label":"b"}`, `{"formatVersion":1,"label":"l","args":"echo hello"}`} {
		if _, _, e := resolveProfile(profileHost{}, ProfileInput{ID: "x", Revision: 1, Document: jsontext.Value(d)}); e == nil {
			t.Fatal("loose schema")
		}
	}
}

func TestReviewedProfileTestConnection(t *testing.T) {
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	bin, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	program, err := filepath.EvalSymlinks(bin)
	if err != nil {
		t.Fatal(err)
	}
	s := NewLocal(root, "test", true)
	defer s.Close()
	work := filepath.Join(root, "Review A")
	if err = os.Mkdir(work, 0700); err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	q := localRequest{Chat: "test-connection", Input: &ProfileInput{ID: "profile", Revision: 1, Project: work, Document: encode(map[string]any{
		"formatVersion": 1, "label": "Account test", "account": "red", "program": program, "args": []string{"--acp-fixture"},
		"environment": map[string]any{"secretRefs": map[string]string{"EXAMPLE_TOKEN": "slot"}},
	})}}
	apply := func(op string) any {
		t.Helper()
		result, e := s.operate(ctx, op, q)
		if e != nil {
			t.Fatal(op, e)
		}
		if strings.Contains(string(encode(result)), "PRIVATE_TEST") {
			t.Fatal("private credential escaped")
		}
		return result
	}
	bind := func(value string) {
		t.Helper()
		token := &profileSecret{Profile: "profile", Account: "red", Alias: "slot", Value: value}
		_, err := s.operate(ctx, "profile_secret", localRequest{Secret: token, Trust: true})
		if err != nil {
			t.Fatal(err)
		}
	}
	if len(apply("profile_preflight").(ProfileReport).Issues) == 0 {
		t.Fatal("unbound account")
	}
	bind("PRIVATE_TEST")
	review := func() {
		x := apply("profile_preflight").(ProfileReport)
		if len(x.Issues) > 0 || x.Fingerprint == "" {
			t.Fatal(x.Issues)
		}
		q.Fingerprint = x.Fingerprint
		p := apply("profile_review").(Review)
		if p.Program != program || p.Workspace != work || p.SHA256 == "" {
			t.Fatal("review incomplete")
		}
		q.Review = p.ID
	}
	review()
	if len(s.manager.jobs) != 0 {
		t.Fatal("preflight launched process")
	}
	if _, e := s.operate(ctx, "profile_test", q); !errors.Is(e, ErrDenied) {
		t.Fatal("implicit trust", e)
	}
	q.Trust = true
	if _, e := s.operate(ctx, "start", q); !errors.Is(e, ErrDenied) {
		t.Fatal("scope mix", e)
	}
	q.Input.Revision++
	if _, e := s.operate(ctx, "profile_test", q); !errors.Is(e, ErrStale) {
		t.Fatal("stale review", e)
	}
	q.Input.Revision--
	bind("PRIVATE_TEST_NEW")
	if _, e := s.operate(ctx, "profile_test", q); !errors.Is(e, ErrStale) {
		t.Fatal("stale binding", e)
	}
	review()
	apply("profile_invalidate")
	if _, e := s.operate(ctx, "profile_test", q); !errors.Is(e, ErrDenied) {
		t.Fatal("revocation", e)
	}
	review()
	result := apply("profile_test")
	if !strings.Contains(string(encode(result)), `"initialized":true`) {
		t.Fatal("did not test")
	}
	if len(s.manager.jobs) != 0 {
		t.Fatal("connection test leaked process")
	}
	if _, e := s.operate(ctx, "profile_test", q); !errors.Is(e, ErrDenied) {
		t.Fatal("double use", e)
	}
}
