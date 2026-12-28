//go:build ironpark

package main

import (
	"bytes"
	"encoding/json/v2"
	v1 "github.com/ironpark/acp-go/schema/v1"
	v2 "github.com/ironpark/acp-go/schema/v2"
)

const dual = true

func accept(kind string, b []byte) bool {
	switch kind {
	case "v2":
		v, e := v2.Decode[v2.PromptResponse](b)
		return e == nil && v.MessageID == "opaque"
	case "unknown":
		v, e := v2.Decode[v2.UpdateSessionNotification](b)
		raw, err := json.Marshal(v.Update)
		return e == nil && err == nil && bytes.Contains(raw, []byte("keep"))
	default:
		v, e := v1.Decode[v1.PromptResponse](b)
		return e == nil && v.StopReason == "end_turn"
	}
}
