//go:build !ironpark && !coder

package main

import (
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
)

const dual = true

func accept(kind string, b []byte) bool {
	switch kind {
	case "v2":
		var v struct {
			Message string `json:"messageId"`
		}
		return json.Unmarshal(b, &v) == nil && v.Message == "opaque"
	case "unknown":
		var v struct {
			Update jsontext.Value `json:"update"`
		}
		return json.Unmarshal(b, &v) == nil && bytes.Contains(v.Update, []byte("keep"))
	default:
		var v struct {
			Stop string `json:"stopReason"`
		}
		return json.Unmarshal(b, &v) == nil && v.Stop == "end_turn"
	}
}
