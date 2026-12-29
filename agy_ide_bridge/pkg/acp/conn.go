package acp

import (
	"bufio"
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"io"
	"strconv"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/acp/internal/contract"
	"github.com/google/uuid"
)

type Limits struct {
	Frame, History, Events, InFlight int
	Call, Decision, Write            time.Duration
}

func DefaultLimits() Limits {
	return Limits{Frame: 4 << 20, History: 8 << 20, Events: 512, InFlight: 32,
		Call: 2 * time.Minute, Decision: time.Minute, Write: 15 * time.Second}
}

func (l Limits) valid() bool {
	return l.Frame >= 256 && l.Frame <= 32<<20 && l.History >= l.Frame+512 && l.History <= 64<<20 &&
		l.Events > 0 && l.Events <= 8192 && l.InFlight > 0 && l.InFlight <= 256 &&
		l.Call > 0 && l.Decision > 0 && l.Write > 0
}

type result struct {
	value jsontext.Value
	err   error
}
type request struct {
	work    *insertion
	method  string
	started bool
	done    chan result
}
type callback struct {
	mcp      *mcpCallback
	commands map[string]*terminalPlan
	internal bool
	cancel   chan struct{}
	previews map[string]*fileProposal
	decision *Decision
	bytes    int
	browser  *BrowserRequest
	id       jsontext.Value
	event    Event
	timer    *time.Timer
}
type write struct {
	key  string
	data []byte
}

type Conn struct {
	compatibility   compatibilityBook
	public          *publicFeed
	linkedPrompt    jsontext.Value
	capture         *workCapture
	branches        map[string]*Branch
	parentFollowup  string
	unannounced     bool
	endedPrompt     bool
	mcpGrants       []*mcpGrant
	mcpTools        map[string]*mcpGrant
	terminals       terminalBook
	items           map[liveItemID]*LiveItem
	childPaths      map[string]childRoot
	toolDetails     map[[2]string]jsontext.Value
	managed         bool
	children        map[string]string
	decisionWinners map[string]string
	controls        controlBook
	stage           *replayStage
	onAccountChange func()
	auth            authBook
	activity        *activityBook
	stoppingTurn    bool
	mu              sync.Mutex
	pipes           Streams
	limits          Limits
	generation      string
	pref            Preference
	features        ClientFeatures
	peer            Peer
	init            bool
	err             error
	next            uint64
	wait            map[string]*request
	incoming        map[string]*callback
	held, queued    int
	out             chan write
	done            chan struct{}
	workers         sync.WaitGroup
	log             logbook
}

func New(pipes Streams, limits Limits) (*Conn, error) {
	if pipes.Input == nil || pipes.Output == nil || !limits.valid() {
		return nil, ErrDenied
	}
	c := &Conn{pipes: pipes, limits: limits, generation: uuid.NewString(), out: make(chan write, 2*limits.InFlight+4), done: make(chan struct{}), wait: map[string]*request{}, incoming: map[string]*callback{}}
	c.log.signal = make(chan struct{})
	c.workers.Go(c.reader)
	c.workers.Go(c.writer)
	if pipes.Diagnostics != nil {
		c.workers.Go(c.drain)
	}
	return c, nil
}

func (c *Conn) Generation() string    { return c.generation }
func (c *Conn) Done() <-chan struct{} { return c.done }
func (c *Conn) Err() error            { c.mu.Lock(); defer c.mu.Unlock(); return c.err }

func (c *Conn) Close() error {
	c.stop(ErrClosed)
	c.workers.Wait()
	return nil
}

func (c *Conn) stop(err error) {
	c.mu.Lock()
	if c.err != nil {
		c.mu.Unlock()
		return
	}
	c.err = err
	for key, p := range c.wait {
		reason := err
		if p.started {
			reason = &Unconfirmed{err}
		}
		p.done <- result{err: reason}
		delete(c.wait, key)
	}
	for _, cb := range c.incoming {
		cb.timer.Stop()
	}
	clear(c.incoming)
	c.held = 0
	c.emit(Event{Kind: "closed"})
	close(c.done)
	c.mu.Unlock()
	c.pipes.Input.Close()
	c.pipes.Output.Close()
	if c.pipes.Diagnostics != nil {
		c.pipes.Diagnostics.Close()
	}
}

// Do not retain or echo even a prefix of stderr. Auth URLs, user data and
// tokens can span arbitrary write boundaries and cannot be redacted reliably.
func (c *Conn) drain() {
	var buf [4096]byte
	for {
		n, e := c.pipes.Diagnostics.Read(buf[:])
		c.log.diagnostics.Add(uint64(n))
		if e != nil || n == 0 {
			return
		}
	}
}

// enqueue is called with the connection lock held. A caller never blocks
// the reader on the writer. Reserve slots and bytes for inbound replies.
func (c *Conn) enqueue(f frame, key string) error {
	if c.err != nil {
		return c.err
	}
	f.RPC = "2.0"
	data, err := json.Marshal(f)
	if err != nil || len(data) > c.limits.Frame {
		return ErrCapacity
	}
	capBytes := c.limits.History
	if key != "" {
		capBytes -= min(capBytes/4, 4096)
	}
	if c.queued+len(data)+1 > capBytes {
		c.log.counts.Rejected++
		return ErrCapacity
	}
	data = append(data, '\n')
	select {
	case c.out <- write{key, data}:
		c.queued += len(data)
		return nil
	default:
		c.log.counts.Rejected++
		return ErrCapacity
	}
}

func (c *Conn) writer() {
	for {
		select {
		case <-c.done:
			return
		case w := <-c.out:
			c.mu.Lock()
			c.queued -= len(w.data)
			if c.err != nil {
				c.mu.Unlock()
				return
			}
			if w.key != "" {
				p := c.wait[w.key]
				if p == nil {
					c.mu.Unlock()
					continue
				}
				p.started = true
			}
			c.mu.Unlock()
			timeout := time.AfterFunc(c.limits.Write, func() { c.stop(ErrWrite) })
			n, e := c.pipes.Input.Write(w.data)
			if !timeout.Stop() {
				return
			}
			if e != nil || n != len(w.data) {
				c.stop(ErrWrite)
				return
			}
			c.mu.Lock()
			c.log.counts.Sent++
			c.mu.Unlock()
		}
	}
}

func (c *Conn) reader() {
	in := bufio.NewReaderSize(c.pipes.Output, min(32<<10, c.limits.Frame+1))
	for {
		raw, err := readFrame(in, c.limits.Frame)
		if err != nil {
			if errors.Is(err, io.EOF) {
				err = ErrClosed
			} else if err != ErrCapacity {
				err = ErrFraming
			}
			c.stop(err)
			return
		}
		if err := c.receive(raw); err != nil {
			c.stop(err)
			return
		}
	}
}

// Initialize exactly once. If a preview probe selects v1 the host can
// reconnect with Stable to negotiate v1 callbacks before opening a session.
func (c *Conn) Initialize(ctx context.Context, pref Preference, f ClientFeatures, release string) (Peer, error) {
	data, err := initialize(pref, f, release)
	if err != nil || release == "" || len(release) > 128 {
		return Peer{}, ErrVersion
	}
	c.mu.Lock()
	if c.init || c.peer.Version != 0 {
		c.mu.Unlock()
		return Peer{}, ErrDenied
	}
	c.init = true
	c.pref = pref
	c.features = f
	c.mu.Unlock()
	_, err = c.call(ctx, "initialize", data)
	if err != nil {
		c.stop(err)
		return Peer{}, err
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	p := c.peer
	p.Capabilities = p.Capabilities.Clone()
	p.AuthMethods = p.AuthMethods.Clone()
	return p, nil
}

type Command struct {
	Contract   int
	Generation string
	Method     string
	Params     jsontext.Value
}

// Do is a local protocol primitive. Host operations must additionally check
// permissions, capability and workspace before constructing a command.
func (c *Conn) Do(ctx context.Context, cmd Command) (jsontext.Value, error) {
	if cmd.Generation != c.generation || cmd.Contract != ContractVersion {
		return nil, ErrStale
	}
	c.mu.Lock()
	peer := c.peer
	c.mu.Unlock()
	m, ok := contract.Lookup(peer.Version, cmd.Method)
	if !ok || cmd.Method == "initialize" || m.Receiver != contract.Agent || !peer.permits(cmd.Method) {
		return nil, ErrDenied
	}
	if len(cmd.Params) > c.limits.Frame {
		return nil, ErrCapacity
	}
	if cmd.Params.Kind() != '{' || !validJSON(cmd.Params) {
		return nil, ErrProtocol
	}
	var target struct {
		Session string `json:"sessionId"`
	}
	if json.Unmarshal(cmd.Params, &target) != nil {
		return nil, ErrProtocol
	}
	if m.Notification {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		c.mu.Lock()
		defer c.mu.Unlock()
		if !c.permitsTarget(cmd.Method, target.Session) {
			return nil, ErrDenied
		}
		return nil, c.enqueue(frame{Method: cmd.Method, Params: cmd.Params}, "")
	}
	return c.call(ctx, cmd.Method, cmd.Params)
}

// A managed child belongs to its announcing agent. Generic session powers
// do not authorize mutations of that child. Caller holds c.mu.
func (c *Conn) permitsTarget(method, id string) bool {
	if c.managed && id != "" && id != c.controls.session && c.children[id] != "" {
		child := c.branches[id]
		return child != nil && method == "session/cancel" && child.Review != ""
	}
	if c.activity == nil || id == "" || id == c.activity.root {
		return true
	}
	child := c.activity.nodes[id]
	return child != nil && method == "session/cancel" && child.CanCancel
}

func (c *Conn) call(ctx context.Context, method string, params jsontext.Value) (jsontext.Value, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	request, err := c.begin(method, params)
	if err != nil {
		return nil, err
	}
	return request.await(ctx)
}

type outbound struct {
	conn    *Conn
	id, key string
	pending *request
}

func (c *Conn) begin(method string, params jsontext.Value) (*outbound, error) {
	if method == "tool_call/cancel" || method == "terminal/cancel" {
		return nil, ErrItemGone
	}
	c.mu.Lock()
	if method == "session/prompt" && (c.controls.view.Held || c.capture != nil && c.capture.revision != c.controls.view.Revision) || (method == "session/set_config_option" || method == "session/set_mode") && c.controls.writeAt != 0 && c.controls.writeAt != c.controls.view.Revision {
		c.mu.Unlock()
		return nil, ErrControls
	}
	if c.auth.blocked && strings.HasPrefix(method, "session/") && method != "session/cancel" && method != "session/close" {
		c.mu.Unlock()
		return nil, ErrAccount
	}
	if c.activity != nil {
		var target struct {
			Session string `json:"sessionId"`
		}
		if json.Unmarshal(params, &target) != nil || !c.permitsTarget(method, target.Session) {
			c.mu.Unlock()
			return nil, ErrDenied
		}
	}
	defer c.mu.Unlock()
	return c.queueLocked(method, params)
}

func (c *Conn) queueLocked(method string, params jsontext.Value) (*outbound, error) {
	if len(c.wait) >= c.limits.InFlight {
		c.log.counts.Rejected++
		return nil, ErrCapacity
	}
	c.next++
	id := "c" + strconv.FormatUint(c.next, 10)
	key := "s" + id
	pending := &request{method: method, done: make(chan result, 1)}
	err := c.enqueue(frame{Method: method, ID: encode(id), Params: params}, key)
	if err == nil {
		c.wait[key] = pending
		if method == "session/prompt" {
			if c.public != nil {
				c.public.prompt(params)
			}
			if c.linkedPrompt != nil {
				c.emit(Event{Kind: "linked_prompt", Params: c.linkedPrompt})
				c.linkedPrompt = nil
			}
			if c.capture != nil {
				c.capture.started = true
			}
			c.endedPrompt = false
			c.parentFollowup = ""
		}
		if method == "session/prompt" && c.activity != nil {
			pending.work = newInsertion()
			c.activity.prompt = pending.work
		}
	}
	if err != nil {
		return nil, err
	}
	return &outbound{c, id, key, pending}, nil
}

func (o *outbound) await(ctx context.Context) (jsontext.Value, error) {
	c, id, key, pending := o.conn, o.id, o.key, o.pending
	timeout := c.limits.Call
	if pending.method == "auth/login" || pending.method == "authenticate" {
		timeout = 10 * time.Minute
	}
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	select {
	case r := <-pending.done:
		return r.value, r.err
	case <-ctx.Done():
		c.mu.Lock()
		if c.wait[key] == nil {
			c.mu.Unlock()
			r := <-pending.done
			return r.value, r.err
		}
		delete(c.wait, key)
		_ = c.closeAuthRequests(key)
		var sendErr error
		if pending.started && c.peer.Version != 0 {
			sendErr = c.enqueue(frame{Method: "$/cancel_request", Params: encode(map[string]string{"requestId": id})}, "")
		}
		c.mu.Unlock()
		if sendErr != nil {
			c.stop(sendErr)
		}
		if pending.started {
			return nil, &Unconfirmed{ctx.Err()}
		}
		return nil, ctx.Err()
	}
}
