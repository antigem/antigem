package acp

import (
	"crypto/rand"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"
	"strings"
)

// Cancellation is a capability on a specific live item in its reporting
// session. Replay, foreground state and a child's session-level controls are
// independent. Omission preserves the last marker and null revokes it.
type liveItemID struct{ session, kind, id string }
type LiveItem struct {
	Session   string `json:"sessionId"`
	Kind      string `json:"kind"`
	ID        string `json:"id"`
	Token     string `json:"review,omitempty"`
	Status    string `json:"status"`
	Requested bool   `json:"requested,omitempty"`
	Final     bool   `json:"final,omitempty"`
	seq       uint64
}

func (c *Conn) trackItem(raw jsontext.Value) {
	if c.peer.Version != 2 {
		return
	}
	var event struct {
		Session string `json:"sessionId"`
		Update  struct {
			Tag          string         `json:"sessionUpdate"`
			ID           string         `json:"toolCallId"`
			Terminal     string         `json:"terminalId"`
			Capabilities jsontext.Value `json:"capabilities"`
			Status       jsontext.Value `json:"status"`
			Exit         jsontext.Value `json:"exitStatus"`
			Command      jsontext.Value `json:"command"`
			RawInput     jsontext.Value `json:"rawInput"`
			Cwd          jsontext.Value `json:"cwd"`
		} `json:"update"`
	}
	if json.Unmarshal(raw, &event) != nil || !c.knownSession(event.Session) {
		return
	}
	u := event.Update
	key := liveItemID{event.Session, "tool_call", u.ID}
	if u.Tag == "terminal_update" {
		key.kind = "terminal"
		key.id = u.Terminal
	} else if u.Tag != "tool_call_update" {
		return
	}
	if !validID(key.id) {
		return
	}
	if c.items == nil {
		c.items = make(map[liveItemID]*LiveItem)
	}
	item := c.items[key]
	if item == nil {
		if len(c.items) >= 512 {
			var oldest *LiveItem
			for _, candidate := range c.items {
				if candidate.Final && (oldest == nil || candidate.seq < oldest.seq) {
					oldest = candidate
				}
			}
			if oldest == nil {
				return
			}
			delete(c.items, liveItemID{oldest.Session, oldest.Kind, oldest.ID})
		}
		item = &LiveItem{Session: key.session, Kind: key.kind, ID: key.id, Status: "pending"}
		if key.kind == "terminal" {
			item.Status = "unknown"
		}
		c.items[key] = item
	}
	item.seq = c.log.seq + 1
	prev := item.Status
	if key.kind == "terminal" && u.Exit != nil {
		if u.Exit.Kind() == 'n' {
			item.Status = "unknown"
		} else {
			item.Status = "exited"
			item.Final = true
		}
	} else if key.kind == "tool_call" && u.Status != nil {
		var status string
		if u.Status.Kind() == 'n' {
			status = "pending"
		} else if json.Unmarshal(u.Status, &status) != nil || !validID(status) {
			status = "unknown"
		}
		item.Status = status
		if status == "completed" || status == "failed" || status == "cancelled" {
			item.Final = true
		}
	}
	if item.Final || item.Requested {
		item.Token = ""
		return
	}
	if u.Capabilities != nil {
		var caps struct {
			Cancel jsontext.Value `json:"cancel"`
		}
		item.Token = ""
		if json.Unmarshal(u.Capabilities, &caps) == nil && caps.Cancel.Kind() == '{' {
			item.Token = rand.Text()
		}
	} else if item.Token != "" && (prev != item.Status || u.RawInput != nil || u.Command != nil || u.Cwd != nil) {
		item.Token = rand.Text()
	}
}
func (c *Conn) liveItems() []LiveItem {
	out := make([]LiveItem, 0, len(c.items))
	for _, item := range c.items {
		out = append(out, *item)
	}
	slices.SortFunc(out, func(a, b LiveItem) int {
		if a.Final != b.Final {
			if a.Final {
				return 1
			}
			return -1
		}
		if a.seq > b.seq {
			return -1
		}
		if a.seq < b.seq {
			return 1
		}
		return strings.Compare(a.ID, b.ID)
	})
	return out
}

func (c *Conn) beginItem(q TerminalAction) (*outbound, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	item := c.items[liveItemID{q.Session, q.Kind, q.ID}]
	if c.peer.Version != 2 || c.auth.blocked || !c.knownSession(q.Session) || item == nil || item.Requested || item.Final || item.Token == "" || item.Token != q.Review {
		return nil, ErrItemGone
	}
	name := "toolCallId"
	if q.Kind == "terminal" {
		name = "terminalId"
	} else if q.Kind != "tool_call" {
		return nil, ErrDenied
	}
	pending, e := c.queueLocked(q.Kind+"/cancel", encode(map[string]string{"sessionId": q.Session, name: q.ID}))
	if e == nil {
		item.Requested = true
		item.Token = ""
	}
	return pending, e
}
