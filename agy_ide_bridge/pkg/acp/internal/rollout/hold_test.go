package rollout

import (
	"strings"
	"testing"
)

func TestIndependentHolds(t *testing.T) {
	release := Release{Origin: "local/test", ID: "demo", Version: "2.0.0"}
	for _, tc := range []struct {
		policy          string
		install, launch bool
	}{
		{"", false, false},
		{"[]", false, false},
		{`[{"operation":"all"}]`, true, true},
		{`[{"operation":"install"}]`, true, false},
		{`[{"operation":"launch","transport":"stdio"}]`, false, true},
		{`[{"operation":"all","profile":"other"}]`, false, false},
		{`[{"operation":"all","origin":"local/test"}]`, true, true},
		{`[{"operation":"all","origin":"local/test","id":"demo","version":"1.0.0"}]`, false, false},
		{`[{"operation":"all","origin":"local/test","id":"demo","version":"2.0.0"}]`, true, true},
		{`[{"operation":"all","origin":"local/other","id":"demo","version":"2.0.0"}]`, false, false},
		{`[{"operation":"launch","profile":"mine"},{"operation":"install","profile":"other"}]`, false, true},
		{`[{"operation":"launch","version":"2.0.0"}]`, true, true},
		{`[{"operation":"allow"}]`, true, true},
		{`[{"operation":"all","unknown":false}]`, true, true},
		{`[{"operation":"install","operation":"launch"}]`, true, true},
		{"null", true, true},
		{"[", true, true},
		{strings.Repeat(" ", 17000), true, true},
	} {
		t.Setenv("ANTIGEM_ACP_HOLD", tc.policy)
		if (Check(Install, "mine", release) != nil) != tc.install || (Check(Launch, "mine", release) != nil) != tc.launch {
			t.Fatal("incorrect hold", tc.policy[:min(len(tc.policy), 80)])
		}
	}
}
