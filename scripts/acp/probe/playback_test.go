package main

import "testing"

// Identical bytes through all three decoders. The probe checks whether
// each implementation accepts the expected value, not full conformance.
func TestPlayback(t *testing.T) {
	cases := []struct {
		name, kind, wire string
		want             bool
	}{
		{"v1/complete", "v1", `{"stopReason":"end_turn"}`, true},
		{"v1/extension", "v1", `{"stopReason":"end_turn","_meta":{"_lab/x":9007199254740993}}`, true},
		{"v1/wrong-stop", "v1", `{"stopReason":"cancelled"}`, false},
		{"v1/no-stop", "v1", `{"messageId":"opaque"}`, false},
		{"v1/null", "v1", `{"stopReason":null}`, false},
		{"v1/wrong-type", "v1", `{"stopReason":12}`, false},
		{"v1/broken", "v1", `{"stopReason":"end_turn"`, false},
		{"v2/inserted", "v2", `{"messageId":"opaque"}`, true},
		{"v2/extra", "v2", `{"messageId":"opaque","future":true}`, true},
		{"v2/missing", "v2", `{"stopReason":"end_turn"}`, false},
		{"v2/wrong-type", "v2", `{"messageId":9}`, false},
		{"v2/unknown", "unknown", `{"sessionId":"a","update":{"sessionUpdate":"_example/novel","keep":12}}`, true},
		{"v2/dropped", "unknown", `{"sessionId":"a","update":{"sessionUpdate":"_example/novel"}}`, false},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if !dual && tc.kind != "v1" {
				t.Skip("no v2 decoder")
			}
			if got := accept(tc.kind, []byte(tc.wire)); got != tc.want {
				t.Fatalf("observed %v, expected %v", got, tc.want)
			}
		})
	}
}

func BenchmarkV1Reply(b *testing.B) {
	data := []byte(inputs[0].raw)
	b.ReportAllocs()
	for b.Loop() {
		if !accept("v1", data) {
			b.Fatal("decode")
		}
	}
}
