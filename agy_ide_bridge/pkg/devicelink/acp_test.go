package devicelink

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/binary"
	"errors"
	"sync/atomic"
	"testing"
	"time"
)

func testACPHost(t *testing.T, host *session, c Conversation, ops ...ConversationOp) func() {
	t.Helper()
	r := &Runtime{ctx: t.Context(), status: Report(Full), net: host.owner}
	host.owner.services.install(Full, nil, nil)
	host.owner.policy.foreground(true)
	withdraw, e := r.publishConversation(host.owner.services, 1, c, ops...)
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(withdraw)
	return withdraw
}
func testACPPacket(t *testing.T, method method, handle [32]byte) []byte {
	t.Helper()
	q := acpPacket{Tag: acpTag, Schema: 1, Key: serviceKey{method, 1}, Handle: handle, Until: time.Now().Unix() + 20}
	rand.Read(q.ID[:])
	data, e := binary.Append(nil, binary.BigEndian, q)
	if e != nil || len(data) != acpHeader {
		t.Fatal(e, len(data))
	}
	if handle != [32]byte{} {
		data = append(data, []byte(`{"conversation":"synthetic"}`)...)
	}
	return data
}
func acpExchange(t *testing.T, c *session, packet []byte, want byte) []byte {
	t.Helper()
	reply, e := c.send(t.Context(), chatEvent, packet)
	if e != nil || len(reply) < 17 || !bytes.Equal(reply[1:17], packet[4:20]) || reply[0] != want {
		t.Fatalf("response %x error %v", reply, e)
	}
	return reply[17:]
}
func acpHandle(t *testing.T, c *session, op method) [32]byte {
	t.Helper()
	offer := acpExchange(t, c, testACPPacket(t, op, [32]byte{}), ok)
	if len(offer) < 36 || offer[32] != 1 || int(offer[33])+34 > len(offer) {
		t.Fatal("missing negotiation")
	}
	var handle [32]byte
	copy(handle[:], offer[:32])
	return handle
}
func TestACPLinkServiceGrants(t *testing.T) {
	for _, tcp := range []bool{false, true} {
		client, host := connectedPair(t, tcp, false)
		var writes atomic.Uint32
		var actor atomic.Bool
		adapter := Conversation{Label: "session", Current: func() bool { return true },
			Describe: func(ConversationOp) ([]byte, error) { return []byte(`{"conversation":"synthetic"}`), nil },
			Writer:   func(grant bool) bool { actor.Store(grant); return true },
			Apply: func(r LinkRequest) ([]byte, error) {
				if r.Peer != host.peer.ID || r.Revision != host.peer.Revision || r.Generation == "" {
					return nil, errDenied
				}
				if r.Op == PromptConversation {
					writes.Add(1)
				}
				return []byte("ok"), nil
			}}
		withdraw := testACPHost(t, host, adapter, ObserveConversation, PromptConversation, StopConversation, DecideConversation, ExportConversation)
		acpExchange(t, client, testACPPacket(t, acpRead, [32]byte{}), denied)
		op := host.owner.services.lookup(serviceKey{acpRead, 1})
		p := host.owner.policy
		review, e := p.reviewAccess(host, op.binding, true)
		if e != nil || p.decide(review.ID, "session", 0) != nil {
			t.Fatal("read", e)
		}
		read := acpHandle(t, client, acpRead)
		if !bytes.Equal(acpExchange(t, client, testACPPacket(t, acpRead, read), ok), []byte("ok")) {
			t.Fatal("snapshot")
		}
		acpExchange(t, client, testACPPacket(t, acpWrite, read), denied)
		entry := host.owner.services.lookup(serviceKey{acpWrite, 1})
		review, e = p.review(host, entry.binding)
		if e != nil || p.decide(review.ID, "session", 0) == nil {
			t.Fatal("durable write grant")
		}
		approveFor(t, host, entry.binding, "once")
		if !actor.Load() {
			t.Fatal("writer not reserved")
		}
		writer := acpHandle(t, client, acpWrite)
		packet := testACPPacket(t, acpWrite, writer)
		acpExchange(t, client, packet, ok)
		acpExchange(t, client, packet, denied)
		if writes.Load() != 1 || actor.Load() {
			t.Fatal("replay or leaked ownership")
		}
		for _, method := range []method{acpDecision, acpCancel, acpHandoff} {
			scope := host.owner.services.lookup(serviceKey{method, 1})
			grant := approveFor(t, host, scope.binding, "once")
			handle := acpHandle(t, client, method)
			if p.revoke(grant.ID) != nil {
				t.Fatal("revoke")
			}
			acpExchange(t, client, testACPPacket(t, method, handle), denied)
		}
		withdraw()
		acpExchange(t, client, testACPPacket(t, acpRead, read), denied)
		probe(t, client, control)
	}
}
func TestACPLinkWithdrawDuringOffer(t *testing.T) {
	client, host := connectedPair(t, false, false)
	ready, release := make(chan struct{}), make(chan struct{})
	withdraw := testACPHost(t, host, Conversation{Label: "action", Current: func() bool { return true },
		Describe: func(ConversationOp) ([]byte, error) { close(ready); <-release; return []byte("private"), nil },
		Apply:    func(LinkRequest) ([]byte, error) { return nil, errDenied }}, DecideConversation)
	entry := host.owner.services.lookup(serviceKey{acpDecision, 1})
	approveFor(t, host, entry.binding, "once")
	data := testACPPacket(t, acpDecision, [32]byte{})
	result := make(chan []byte, 1)
	go func() { out, _ := client.send(t.Context(), chatEvent, data); result <- out }()
	select {
	case <-ready:
	case <-time.After(3 * time.Second):
		close(release)
		t.Fatal("offer did not start")
	}
	withdraw()
	close(release)
	if out := <-result; len(out) != 17 || out[0] != denied || bytes.Contains(out, []byte("private")) {
		t.Fatal("late approval descriptor")
	}
	if _, e := client.send(t.Context(), transfer, data); !errors.Is(e, errCapability) {
		t.Fatal("wrong lane", e)
	}
	data[1] = 9
	if _, e := client.send(t.Context(), chatEvent, data); !errors.Is(e, errCapability) {
		t.Fatal("unknown contract", e)
	}
}
func TestACPLinkOnlyRejectsPublishing(t *testing.T) {
	r := &Runtime{ctx: context.Background(), status: Report(LinkOnly)}
	if _, e := r.PublishConversation(1, Conversation{Label: "test", Current: func() bool { return true },
		Describe: func(ConversationOp) ([]byte, error) { return nil, nil }, Apply: func(LinkRequest) ([]byte, error) { return nil, nil }}, ObserveConversation); e == nil {
		t.Fatal("link-only process became host")
	}
	for _, size := range []int{0, 4, acpHeader - 1, acpHeader + acpPayload + 1} {
		if _, code := parseACP(make([]byte, size)); code == ok {
			t.Fatal("invalid frame size")
		}
	}
}
