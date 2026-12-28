package contract

import "testing"

func TestScope(t *testing.T) {
	for _, tc := range []struct {
		version      int
		name         string
		receiver     Receiver
		notification bool
	}{
		{1, "fs/read_text_file", Client, false}, {2, "fs/read_text_file", 0, false},
		{2, "terminal/cancel", Agent, false}, {1, "terminal/cancel", 0, false},
		{1, "session/update", Client, true}, {2, "session/update", Client, true},
		{1, "session/load", Agent, false}, {2, "session/load", 0, false},
		{2, "$/cancel_request", Protocol, true}, {1, "session/cancel", Agent, true},
		{2, "session/rewind", 0, false}, {1, "session/fork", 0, false},
		{3, "session/prompt", 0, false},
	} {
		m, ok := Lookup(tc.version, tc.name)
		if ok != (tc.receiver != 0) || m.Receiver != tc.receiver || m.Notification != tc.notification {
			t.Error(tc, m, ok)
		}
	}
	if !KnownUpdate(1, "plan") || KnownUpdate(2, "plan") || !KnownUpdate(2, "state_update") || KnownUpdate(1, "state_update") || KnownUpdate(2, "_future") {
		t.Fatal("dialect drift")
	}
}
