// Package rollout applies host operator refusals. A hold never authorizes
// anything. Normal source, ownership and trust checks still apply.
package rollout

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"os"
	"strings"
	"unicode"
)

var ErrHeld = errors.New("ACP release held by host")

const (
	Install = "install"
	Launch  = "launch"
)

type Release struct {
	Origin  string `json:"origin,omitempty"`
	ID      string `json:"id,omitempty"`
	Version string `json:"version,omitempty"`
}

type rule struct {
	Release
	Operation string `json:"operation"`
	Profile   string `json:"profile,omitempty"`
	Transport string `json:"transport,omitempty"`
}

func (r rule) valid() bool {
	if r.Operation != "all" && r.Operation != Install && r.Operation != Launch {
		return false
	}
	if r.Transport != "" && (r.Transport != "stdio" || r.Operation == Install) {
		return false
	}
	if r.ID != "" && r.Origin == "" || r.Version != "" && r.ID == "" {
		return false
	}
	for _, v := range []string{r.Profile, r.Origin, r.ID, r.Version} {
		if len(v) > 2048 || strings.TrimSpace(v) != v || strings.IndexFunc(v, unicode.IsControl) >= 0 {
			return false
		}
	}
	return true
}

// Check is called at admission, including after review. Read only the
// bridge's environment, never the agent's environment or the profile's
// policy map. A malformed rule list holds new work, not inspection or stop.
func Check(operation, profile string, source Release) error {
	raw := os.Getenv("ANTIGEM_ACP_HOLD")
	if raw == "" {
		return nil
	}
	var rules []rule
	if len(raw) > 16384 || jsontext.Value(raw).Kind() != '[' || json.Unmarshal([]byte(raw), &rules, json.RejectUnknownMembers(true)) != nil || len(rules) > 64 {
		return ErrHeld
	}
	for _, r := range rules {
		if !r.valid() {
			return ErrHeld
		}
		if r.Operation != "all" && r.Operation != operation || r.Transport != "" && operation != Launch {
			continue
		}
		if r.Profile != "" && r.Profile != profile || r.Origin != "" && r.Origin != source.Origin || r.ID != "" && r.ID != source.ID || r.Version != "" && r.Version != source.Version {
			continue
		}
		return ErrHeld
	}
	return nil
}
