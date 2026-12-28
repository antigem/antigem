package acp

import (
	"context"
	"encoding/json/jsontext"
	"sort"
	"sync/atomic"
)

// Cursor identifies an applied prefix in one process generation. A new
// subscriber starts at sequence zero for the generation it was handed.
type Cursor struct {
	Generation string `json:"generation"`
	Seq        uint64 `json:"seq"`
}

type Event struct {
	Cursor
	Kind   string         `json:"kind"`
	Method string         `json:"method"`
	Ticket string         `json:"ticket,omitempty"`
	Params jsontext.Value `json:"params,omitzero"`
}

func (e Event) size() int   { return len(e.Params) + len(e.Method) + len(e.Ticket) + 128 }
func (e Event) copy() Event { e.Params = e.Params.Clone(); return e }

type Metrics struct {
	Pending, Callbacks, Outbound, RetainedBytes                 int
	Received, Sent, Dropped, Ignored, Rejected, DiagnosticBytes uint64
}

type Snapshot struct {
	Sessions map[string]Activity `json:"sessions,omitempty"`
	Cursor
	Contract int
	Dialect  int
	Closed   bool
	Pending  []Event
	Metrics  Metrics
}

type logbook struct {
	recovery      []Event
	recoveryBytes int
	retain        bool
	events        []Event
	bytes         int
	seq           uint64
	signal        chan struct{}
	counts        Metrics
	diagnostics   atomic.Uint64
}

func (c *Conn) emit(e Event) Event {
	b := &c.log
	b.seq++
	e.Cursor = Cursor{c.generation, b.seq}
	if c.public != nil {
		c.public.observe(e)
	}
	if c.capture != nil {
		c.capture.observe(e)
	}
	b.events = append(b.events, e)
	b.bytes += e.size()
	for b.bytes > c.limits.History || len(b.events) > c.limits.Events {
		if b.retain {
			b.recovery = append(b.recovery, b.events[0])
			b.recoveryBytes += b.events[0].size()
			for b.recoveryBytes > min(c.limits.History, 2<<20) || len(b.recovery) > 4096 {
				b.recoveryBytes -= b.recovery[0].size()
				b.recovery[0] = Event{}
				b.recovery = b.recovery[1:]
			}
		}
		b.bytes -= b.events[0].size()
		b.events[0] = Event{}
		b.events = b.events[1:]
		b.counts.Dropped++
	}
	close(b.signal)
	b.signal = make(chan struct{})
	return e
}

// Snapshot captures the high water mark and live decisions in the same lock.
// It does not claim that the peer can restore missing session history.
func (c *Conn) Snapshot() Snapshot {
	c.mu.Lock()
	defer c.mu.Unlock()
	b := &c.log
	s := Snapshot{Cursor: Cursor{c.generation, b.seq}, Contract: ContractVersion, Dialect: c.peer.Version, Closed: c.err != nil, Metrics: b.counts}
	if c.activity != nil {
		s.Sessions = c.activity.snapshot()
	}
	s.Metrics.Pending = len(c.wait)
	s.Metrics.Callbacks = len(c.incoming)
	s.Metrics.Outbound = c.queued
	s.Metrics.RetainedBytes = b.bytes + b.recoveryBytes
	s.Metrics.DiagnosticBytes = b.diagnostics.Load()
	for _, p := range c.incoming {
		if !p.internal {
			s.Pending = append(s.Pending, p.event.copy())
		}
	}
	sort.Slice(s.Pending, func(i, j int) bool { return s.Pending[i].Seq < s.Pending[j].Seq })
	return s
}

// Next parks without API calls. Consumers can take independent pages. A missed
// prefix requires an explicit snapshot; never silently jump a dropped event.
func (c *Conn) Next(ctx context.Context, after Cursor, limit int) ([]Event, error) {
	if after.Generation != c.generation {
		return nil, ErrStale
	}
	if limit < 1 || limit > 128 {
		return nil, ErrCapacity
	}
	for {
		c.mu.Lock()
		b := &c.log
		first := b.seq - uint64(len(b.events))
		switch {
		case after.Seq < first || after.Seq > b.seq:
			c.mu.Unlock()
			return nil, ErrGap
		case after.Seq < b.seq:
			rows := b.events[after.Seq-first:]
			result := make([]Event, min(limit, len(rows)))
			for i := range result {
				result[i] = rows[i].copy()
			}
			c.mu.Unlock()
			return result, nil
		case c.err != nil:
			err := c.err
			c.mu.Unlock()
			return nil, err
		}
		wake := b.signal
		c.mu.Unlock()
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-wake:
		}
	}
}

// A second, bounded window only for managed sessions can bridge short viewer
// outages. Never synthesize a new request from an expired ticket.
func (c *Conn) recoverPage(after Cursor) ([]Event, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	b := &c.log
	if after.Generation != c.generation {
		return nil, ErrStale
	}
	first := b.seq - uint64(len(b.events)+len(b.recovery))
	if after.Seq < first || after.Seq >= b.seq {
		return nil, ErrGap
	}
	pending := map[string]bool{}
	for _, cb := range c.incoming {
		pending[cb.event.Ticket] = true
	}
	out := make([]Event, 0, 64)
	offset := int(after.Seq - first)
	for i := offset; i < len(b.recovery)+len(b.events) && len(out) < 64; i++ {
		var item Event
		if i < len(b.recovery) {
			item = b.recovery[i]
		} else {
			item = b.events[i-len(b.recovery)]
		}
		if item.Kind == "request" && !pending[item.Ticket] {
			item = Event{Cursor: item.Cursor, Kind: "expired"}
		}
		out = append(out, item.copy())
	}
	return out, nil
}
func (m *Manager) recoverEvents(v Viewer, actor string, after Cursor) ([]Event, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	r, e := m.viewer(v, actor)
	if e != nil {
		return nil, e
	}
	return r.process.conn.recoverPage(after)
}
