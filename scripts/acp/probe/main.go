// Compare decoding and retention of both published dialects. Only fixed local input.
package main

import (
	"fmt"
	"os"
	"runtime"
	"time"
)

var inputs = []struct{ kind, raw string }{
	{"v1", `{"stopReason":"end_turn"}`},
	{"v2", `{"messageId":"opaque"}`},
	{"unknown", `{"sessionId":"a","update":{"sessionUpdate":"_example/novel","keep":12}}`},
	{"invalid", `{"stopReason":null}`},
}

func main() {
	for _, c := range inputs {
		if !dual && (c.kind == "v2" || c.kind == "unknown") {
			fmt.Println(c.kind, "unavailable")
			continue
		}
		ok := accept(c.kind, []byte(c.raw))
		fmt.Printf("%s %v\n", c.kind, ok)
		if ok != (c.kind != "invalid") {
			os.Exit(1)
		}
	}
	var m0, m1 runtime.MemStats
	runtime.GC()
	runtime.ReadMemStats(&m0)
	start := time.Now()
	for i := 0; i < 10000; i++ {
		if !accept("v1", []byte(inputs[0].raw)) {
			os.Exit(2)
		}
	}
	runtime.ReadMemStats(&m1)
	fmt.Printf("v1 ns/op %d bytes/op %d\n", time.Since(start).Nanoseconds()/10000, (m1.TotalAlloc-m0.TotalAlloc)/10000)
}
