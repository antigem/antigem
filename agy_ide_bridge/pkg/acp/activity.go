package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
)

// Activity is state for one session, not a running flag inferred from text.
// A nil Background means unreported. A non-nil empty list means known empty.
type Activity struct {
	Parent     string           `json:"parent,omitempty"`
	State      string           `json:"state"`
	Epoch      uint64           `json:"epoch"`
	Background []jsontext.Value `json:"background,emitnull"`
	CanCancel  bool             `json:"canCancel"`
	Reason     string           `json:"reason,omitempty"`
	active     bool
}

type activityBook struct {
	root   string
	nodes  map[string]*Activity
	prompt *insertion
}

// Correlate the canonical echo with the response using the opaque message ID.
// A held prompt can outlive unrelated epochs and an acknowledgment can be
// delivered after its own epoch ended.
type insertion struct {
	accepted  string
	echoes    map[string]uint64
	finished  map[uint64]string
	outcome   chan string
	delivered bool
}

func newInsertion() *insertion {
	return &insertion{echoes: make(map[string]uint64), finished: make(map[uint64]string), outcome: make(chan string, 1)}
}
func (p *insertion) check() {
	epoch, seen := p.echoes[p.accepted]
	if p.delivered || !seen || p.accepted == "" {
		return
	}
	if reason, ok := p.finished[epoch]; ok {
		p.outcome <- reason
		p.delivered = true
	}
}

func (p *insertion) ack(raw jsontext.Value) error {
	var result struct {
		ID string `json:"messageId"`
	}
	if json.Unmarshal(raw, &result) != nil || result.ID == "" || len(result.ID) > 1024 {
		return ErrProtocol
	}
	p.accepted = result.ID
	p.check()
	return nil
}

func (b *activityBook) register(root string) error {
	if root == "" || len(root) > 1024 {
		return ErrProtocol
	}
	if b.root != "" && b.root != root {
		return ErrProtocol
	}
	if b.nodes == nil {
		b.nodes = map[string]*Activity{root: {State: "idle"}}
	}
	b.root = root
	return nil
}

func (b *activityBook) update(params jsontext.Value) error {
	var msg struct {
		Session string `json:"sessionId"`
		Update  struct {
			Tag          string           `json:"sessionUpdate"`
			Child        string           `json:"sessionId"`
			ID           string           `json:"messageId"`
			Capabilities jsontext.Value   `json:"capabilities"`
			State        jsontext.Value   `json:"state"`
			Reason       string           `json:"stopReason"`
			Background   []jsontext.Value `json:"background"`
		} `json:"update"`
	}
	if json.Unmarshal(params, &msg) != nil || msg.Session == "" || len(msg.Session) > 1024 {
		return ErrProtocol
	}
	if b.root == "" {
		if e := b.register(msg.Session); e != nil {
			return e
		}
	}
	node := b.nodes[msg.Session]
	if node == nil {
		return ErrProtocol
	}
	u := msg.Update
	switch u.Tag {
	case "subagent_update":
		if u.Child == "" || len(u.Child) > 1024 || u.Child == msg.Session || u.Child == b.root {
			return ErrProtocol
		}
		child := b.nodes[u.Child]
		if child == nil {
			if len(b.nodes) >= 128 {
				return ErrCapacity
			}
			child = &Activity{Parent: msg.Session, State: "unknown"}
			b.nodes[u.Child] = child
		} else if child.Parent != msg.Session {
			return ErrProtocol
		}
		if u.Capabilities != nil {
			var caps map[string]jsontext.Value
			if json.Unmarshal(u.Capabilities, &caps) != nil {
				return ErrProtocol
			}
			child.CanCancel = caps["cancel"].Kind() == '{'
		}
		if u.State != nil {
			var state struct {
				Phase string `json:"state"`
			}
			if json.Unmarshal(u.State, &state) != nil {
				return ErrProtocol
			}
			if state.Phase == "" {
				state.Phase = "unknown"
			}
			child.State = state.Phase
		}
	case "user_message", "user_message_chunk", "agent_message", "agent_message_chunk", "agent_thought", "agent_thought_chunk", "session_message", "session_message_chunk":
		if u.ID == "" || len(u.ID) > 1024 {
			return ErrProtocol
		}
		if p := b.prompt; p != nil && msg.Session == b.root && (u.Tag == "user_message" || u.Tag == "user_message_chunk") {
			if _, ok := p.echoes[u.ID]; !ok {
				if len(p.echoes) >= 128 {
					return ErrCapacity
				}
				epoch := node.Epoch
				if !node.active {
					epoch++
				}
				p.echoes[u.ID] = epoch
			}
			p.check()
		}
	case "state_update":
		var state string
		if json.Unmarshal(u.State, &state) != nil || state == "" {
			return ErrProtocol
		}
		if len(u.Background) > 128 {
			return ErrCapacity
		}
		retained := 0
		for _, item := range u.Background {
			retained += len(item)
			if item.Kind() != '{' {
				return ErrProtocol
			}
		}
		if retained > 32<<10 {
			return ErrCapacity
		}
		node.Background = u.Background
		switch state {
		case "running", "requires_action":
			if !node.active {
				node.Epoch++
				node.active = true
			}
			node.Reason = ""
		case "idle":
			if node.active {
				reason := u.Reason
				switch reason {
				case "end_turn", "max_tokens", "max_turn_requests", "refusal", "cancelled", "error":
				default:
					reason = "unspecified"
				}
				node.Reason = reason
				if p := b.prompt; p != nil && msg.Session == b.root {
					if len(p.finished) >= 128 {
						return ErrCapacity
					}
					p.finished[node.Epoch] = reason
					p.check()
				}
				node.active = false
			}
		default:
			state = "unknown"
		}
		node.State = state
	}
	return nil
}

func (b *activityBook) snapshot() map[string]Activity {
	if len(b.nodes) == 0 {
		return nil
	}
	result := make(map[string]Activity, len(b.nodes))
	for id, node := range b.nodes {
		copy := *node
		if node.Background != nil {
			copy.Background = make([]jsontext.Value, len(node.Background))
			for i, v := range node.Background {
				copy.Background[i] = v.Clone()
			}
		}
		result[id] = copy
	}
	return result
}
