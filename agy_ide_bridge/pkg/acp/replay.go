package acp

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
)

var ErrReplay = errors.New("incomplete ACP replay")
var ErrCursor = errors.New("invalid ACP paging cursor")
var ErrSession = errors.New("missing ACP session")

type setupItem struct {
	Session string         `json:"session"`
	Update  jsontext.Value `json:"update"`
	Replay  bool           `json:"replay"`
}
type sessionSetup struct {
	Prompt       PromptCaps          `json:"prompt"`
	Controls     ControlView         `json:"controls"`
	Session      string              `json:"session"`
	Cursor       Cursor              `json:"cursor"`
	Updates      []setupItem         `json:"updates"`
	Warning      bool                `json:"warning"`
	Restored     bool                `json:"restored"`
	Result       jsontext.Value      `json:"-"`
	Capabilities sessionCapabilities `json:"capabilities"`
}

// Collect setup notifications separately until the matching response arrives.
// A child's marker never advances its parent's replay. On failure no collected
// text or callback can become a live session merely because a marker arrived.
type replayStage struct {
	method, root string
	v            int
	replay       bool
	markers      map[string]bool
	parents      map[string]string
	size         int
	done         bool
	setup        sessionSetup
}

func newStage(v int, method, id string, replay bool) *replayStage {
	s := &replayStage{v: v, method: method, root: id, replay: replay, markers: map[string]bool{}, parents: map[string]string{}}
	if id != "" {
		s.markers[id] = false
		s.parents[id] = ""
	}
	return s
}

func (s *replayStage) add(raw jsontext.Value) (jsontext.Value, error) {
	var msg struct {
		ID     string         `json:"sessionId"`
		Update jsontext.Value `json:"update"`
	}
	if json.Unmarshal(raw, &msg) != nil || msg.ID == "" || len(msg.ID) > 1024 {
		return nil, ErrProtocol
	}
	var u struct {
		Kind  string `json:"sessionUpdate"`
		Child string `json:"sessionId"`
	}
	if json.Unmarshal(msg.Update, &u) != nil || u.Kind == "" {
		return nil, ErrProtocol
	}
	if s.root == "" {
		s.root = msg.ID
		s.markers[msg.ID] = false
		s.parents[msg.ID] = ""
	}
	past, known := s.markers[msg.ID]
	if !known {
		return nil, ErrProtocol
	}
	if u.Kind == "replay_complete" {
		if !s.replay || s.v != 2 || past {
			return nil, ErrProtocol
		}
		s.markers[msg.ID] = true
		return nil, nil
	}
	historical := s.replay && !past
	if u.Kind == "subagent_update" {
		if u.Child == "" || len(u.Child) > 1024 || u.Child == s.root || u.Child == msg.ID {
			return nil, ErrProtocol
		}
		if old, ok := s.parents[u.Child]; ok && old != msg.ID {
			return nil, ErrProtocol
		}
		if _, ok := s.markers[u.Child]; !ok {
			if len(s.markers) >= 128 {
				return nil, ErrCapacity
			}
			s.markers[u.Child] = false
			s.parents[u.Child] = msg.ID
		}
		// Replayed capabilities are presentation history, never action grants.
		if historical {
			var fields map[string]jsontext.Value
			if json.Unmarshal(msg.Update, &fields) != nil {
				return nil, ErrProtocol
			}
			fields["capabilities"] = encode(struct{}{})
			delete(fields, "state")
			msg.Update = encode(fields)
			raw = encode(msg)
		}
	}
	if len(s.setup.Updates) >= 10000 || s.size+len(raw) > 6<<20 {
		return nil, ErrCapacity
	}
	s.size += len(raw)
	s.setup.Updates = append(s.setup.Updates, setupItem{msg.ID, msg.Update, historical})
	if historical && u.Kind != "subagent_update" {
		return nil, nil
	}
	return raw, nil
}

func (s *replayStage) finish(raw jsontext.Value, cursor Cursor) error {
	if raw.Kind() != '{' {
		return ErrProtocol
	}
	var id struct {
		Session string `json:"sessionId"`
	}
	if json.Unmarshal(raw, &id) != nil {
		return ErrProtocol
	}
	if s.method == "session/new" && id.Session == "" {
		return ErrProtocol
	}
	if s.root == "" {
		s.root = id.Session
	}
	if s.root == "" || len(s.root) > 1024 || id.Session != "" && s.root != id.Session {
		return ErrProtocol
	}
	if s.v == 2 && s.replay {
		for _, seen := range s.markers {
			if !seen {
				s.setup.Warning = true
			}
		}
	}
	s.setup.Session = s.root
	s.setup.Result = raw.Clone()
	s.setup.Cursor = cursor
	s.setup.Restored = s.replay
	s.done = true
	return nil
}
