//go:build coder

package main

import (
	"encoding/json"
	acp "github.com/coder/acp-go-sdk"
)

const dual = false

func accept(kind string, b []byte) bool {
	var v acp.PromptResponse
	return json.Unmarshal(b, &v) == nil && v.StopReason == "end_turn"
}
