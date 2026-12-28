package devicelink

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"maps"
	"time"
)

// Named ACP operations use a separate tag on the established chat lane.
// Session IDs, executable paths and actors are selected by the host only.
const (
	acpTag     = 10
	acpSchema  = 1
	acpHeader  = 60
	acpPayload = 14 << 10
)
const (
	acpRead method = 7 + iota
	acpWrite
	acpCancel
	acpDecision
	acpHandoff
)
const (
	chatCancel  operation = "chat.cancel"
	chatHandoff operation = "chat.handoff"
)

type ConversationOp uint8

const (
	ObserveConversation ConversationOp = 7 + iota
	PromptConversation
	StopConversation
	DecideConversation
	ExportConversation
)

type LinkRequest struct {
	Peer, Revision, Generation string
	Nonce                      string
	Op                         ConversationOp
	Payload                    []byte
}
type Conversation struct {
	Label   string
	Current func() bool
	Writer  func(bool) bool
	// The descriptor is returned only after the host has granted the
	// exact operation. It must never carry the local viewer credential.
	Describe func(ConversationOp) ([]byte, error)
	Apply    func(LinkRequest) ([]byte, error)
}

func conversationOperation(kind method) operation {
	switch kind {
	case acpRead:
		return chatRead
	case acpWrite:
		return chatWrite
	case acpCancel:
		return chatCancel
	case acpDecision:
		return chatApprove
	case acpHandoff:
		return chatHandoff
	}
	return ""
}

// Publish installs a volatile, revocable set of local targets. It does not
// grant them to anyone. A stale revoker cannot affect a replacement slot.
func (r *Runtime) PublishConversation(slot byte, c Conversation, ops ...ConversationOp) (func(), error) {
	return r.publishConversation(&r.services, slot, c, ops...)
}
func (r *Runtime) publishConversation(registry *serviceRegistry, slot byte, c Conversation, ops ...ConversationOp) (func(), error) {
	if slot == 0 || slot > 6 || len(ops) == 0 || len(ops) > 5 || c.Current == nil || c.Describe == nil || c.Apply == nil || !safeReviewPath(c.Label) || c.Label == "" {
		return nil, errDenied
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.ctx.Err() != nil || r.status.Mode == LinkOnly || !c.Current() {
		return nil, errDenied
	}
	table := registry.Load()
	if table == nil {
		return nil, errDenied
	}
	next := maps.Clone(table.table)
	res := nonce()
	var keys []serviceKey
	for _, op := range ops {
		k := serviceKey{method(op), slot}
		o := conversationOperation(k.Method)
		if o == "" || next[k] != nil {
			return nil, errBusy
		}
		entry := &service{key: k, label: c.Label, conversation: &c}
		entry.binding = binding{target{o, 1, actor{"human", "local"}, res}, func() bool { return registry.lookup(k) == entry && c.Current() }}
		next[k] = entry
		keys = append(keys, k)
	}
	registry.Store(&services{next})
	return func() {
		r.mu.Lock()
		list := registry.Load()
		if list != nil {
			entries := maps.Clone(list.table)
			for _, k := range keys {
				if entry := entries[k]; entry != nil && entry.Resource == res {
					delete(entries, k)
				}
			}
			registry.Store(&services{entries})
		}
		n := r.net
		r.mu.Unlock()
		if n != nil {
			p := n.policy
			p.mu.Lock()
			if p.pending != nil && p.pending.Resource == res {
				p.pending = nil
			}
			for _, g := range p.grants {
				if g.Resource == res {
					p.remove(g, "withdrawn")
				}
			}
			p.mu.Unlock()
		}
	}, nil
}

type acpPacket struct {
	Tag, Schema byte
	Key         serviceKey
	ID          [16]byte
	Until       int64
	Handle      [32]byte
}

func parseACP(data []byte) (p acpPacket, code byte) {
	if len(data) < acpHeader || len(data) > acpHeader+acpPayload || data[0] != acpTag {
		return p, invalid
	}
	if data[1] != acpSchema {
		return p, incompatible
	}
	if _, e := binary.Decode(data[:acpHeader], binary.BigEndian, &p); e != nil || p.ID == [16]byte{} || p.Key.Slot == 0 || p.Key.Slot > 6 {
		return p, invalid
	}
	if conversationOperation(p.Key.Method) == "" {
		return p, unsupported
	}
	if (p.Handle == [32]byte{}) != (len(data) == acpHeader) {
		return p, invalid
	}
	if p.Until <= time.Now().Unix() || p.Until > time.Now().Unix()+30 {
		return p, serviceExpired
	}
	return p, ok
}

func (s *session) acpFrame(data []byte) []byte {
	q, code := parseACP(data)
	if code != ok || s.minor < 1 {
		return []byte{unsupported}
	}
	reply := append([]byte{denied}, q.ID[:]...)
	if s.peer.Guest != 0 || s.owner.background.Load() {
		return reply
	}
	entry := s.owner.services.lookup(q.Key)
	if entry == nil || entry.conversation == nil || s.validate() != nil {
		return reply
	}
	p := s.owner.policy
	p.mu.Lock()
	var active *grant
	for _, g := range p.grants {
		if p.allowed(g, s, entry.target) {
			active = g
			break
		}
	}
	if active == nil {
		p.record(entry.Operation, "denied")
		p.mu.Unlock()
		return reply
	}
	if q.Handle == [32]byte{} {
		handle := active.handle
		p.mu.Unlock()
		version := bridgeVersion()
		if !validLabel(version) || version == "unknown" {
			reply[0] = incompatible
			return reply
		}
		meta, e := entry.conversation.Describe(ConversationOp(q.Key.Method))
		if e != nil || len(meta) > acpPayload-128 {
			return reply
		}
		p.mu.Lock()
		defer p.mu.Unlock()
		if p.grants[active.ID] != active || !p.allowed(active, s, entry.target) || s.owner.background.Load() || q.Until <= time.Now().Unix() {
			return reply
		}
		reply[0] = ok
		reply = append(reply, handle[:]...)
		reply = append(reply, acpSchema, byte(len(version)))
		reply = append(reply, version...)
		return append(reply, meta...)
	}
	if active.handle != q.Handle {
		p.mu.Unlock()
		return reply
	}
	lease, e := p.openLocked(s, entry.target)
	p.mu.Unlock()
	if e != nil {
		if e == errBusy {
			reply[0] = serviceBusy
		}
		return reply
	}
	defer lease.close()
	request := LinkRequest{Peer: s.peer.ID, Revision: s.peer.Revision, Generation: hex.EncodeToString(s.generation[:]), Nonce: hex.EncodeToString(q.ID[:]), Op: ConversationOp(q.Key.Method), Payload: data[acpHeader:]}
	var body []byte
	execute := func() error {
		if q.Until <= time.Now().Unix() || s.owner.background.Load() {
			return errExpired
		}
		body, e = entry.conversation.Apply(request)
		if len(body) > acpPayload {
			return errBusy
		}
		return e
	}
	if q.Key.Method == acpRead || q.Key.Method == acpHandoff {
		e = lease.apply(execute)
	} else {
		// The receiver keeps transport receipts. The ACP owner additionally
		// fences delivery across connection generations with its own journal.
		var id [32]byte
		copy(id[:16], q.ID[:])
		copy(id[16:], q.ID[:])
		var state outcome
		state, e = lease.commit(hex.EncodeToString(id[:]), time.Unix(q.Until, 0), data, execute)
		if e == nil && (state != committed || body == nil) {
			e = errConflict
		}
	}
	if e != nil {
		switch {
		case errors.Is(e, errBusy):
			reply[0] = serviceBusy
		case errors.Is(e, errExpired):
			reply[0] = serviceExpired
		case errors.Is(e, errConflict):
			reply[0] = stale
		}
		return reply
	}
	reply[0] = ok
	return append(reply, body...)
}

func (s *ipcSession) acpIPC(data []byte) []byte {
	if len(data) < 128+acpHeader || s.pairing == nil || s.background {
		return []byte{denied}
	}
	n := s.runtime.currentNetwork()
	if n == nil || n.pins != s.pairing.pins || n.pins.local != hex.EncodeToString(data[:32]) {
		return []byte{stale}
	}
	peer := hex.EncodeToString(data[32:64])
	c := n.lookup(peer)
	if c == nil || c.peer.Guest != 0 || c.peer.Revision != hex.EncodeToString(data[64:96]) || !bytes.Equal(c.generation[:], data[96:128]) {
		return []byte{stale}
	}
	q, code := parseACP(data[128:])
	if code != ok {
		return []byte{code}
	}
	if c.minor < 1 {
		return []byte{unsupported}
	}
	ctx, stop := context.WithTimeout(n.ctx, 2*time.Second)
	defer stop()
	reply, e := c.send(ctx, chatEvent, data[128:])
	switch {
	case errors.Is(e, errCapability):
		return []byte{unsupported}
	case errors.Is(e, errBusy):
		return []byte{serviceBusy}
	case e != nil:
		return []byte{serviceOffline}
	case n.lookup(peer) != c || c.validate() != nil:
		return []byte{stale}
	case len(reply) == 1 && (reply[0] == unsupported || reply[0] == denied):
		return reply
	case len(reply) < 17 || len(reply) > acpPayload+17 || !bytes.Equal(reply[1:17], q.ID[:]):
		return []byte{invalid}
	case reply[0] != ok:
		if len(reply) != 17 {
			return []byte{invalid}
		}
		return reply[:1]
	}
	return reply
}
