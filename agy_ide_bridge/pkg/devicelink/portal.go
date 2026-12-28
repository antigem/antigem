package devicelink

import (
	"context"
	"net/netip"
	"sync"
)

// Portal is the private UI transport of an already running, loopback-only
// full bridge. It shares the normal profile lock and enrollment codec. An
// explicit listen is still required. No second executable or local TCP port.
type Portal struct {
	Runtime *Runtime
	mu      sync.Mutex
	ipc     *ipcSession
}

func OpenPortal(ctx context.Context, state, profile, bind string) (*Portal, error) {
	addr, e := netip.ParseAddrPort(bind)
	if e != nil {
		return nil, errOptions
	}
	r, e := openRuntime(ctx, Options{Managed: true, IPC: true, Mode: LinkOnly, State: state, Profile: profile, Bind: addr})
	if e != nil {
		return nil, e
	}
	r.promoteFull()
	r.RegisterServices(nil, nil)
	r.BridgeReady()
	return &Portal{Runtime: r, ipc: &ipcSession{runtime: r}}, nil
}
func (p *Portal) Exchange(kind string, body []byte) ([]byte, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.Runtime.ctx.Err() != nil || len(body) > chunkLimit {
		return nil, errDenied
	}
	var code byte
	var result []byte
	switch kind {
	case "pair":
		code, result = p.ipc.apply(enrollmentCapability, 1, body)
	case "conversation":
		if len(body) < 128+acpHeader || body[128] != acpTag {
			return nil, errDenied
		}
		code, result = p.ipc.apply(serviceCapability, 1, body)
	case "foreground", "background":
		op := foregroundLink
		if kind == "background" {
			op = backgroundLink
		}
		code, result = p.ipc.apply(lifecycle, op, nil)
	default:
		return nil, errDenied
	}
	if code != ok || len(result) > 16384 {
		return nil, errDenied
	}
	return result, nil
}
func (p *Portal) Close() {
	p.Runtime.Drain()
	p.mu.Lock()
	p.ipc.withdraw()
	p.Runtime.Close()
	p.mu.Unlock()
}
