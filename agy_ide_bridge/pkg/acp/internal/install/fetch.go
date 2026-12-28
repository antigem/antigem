package install

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

type downloader func(*http.Request) (*http.Response, error)

// Keep network policy independent of the chat client, localhost proxy,
// current account and routes used to authenticate the execution host.
func publicURL(u *url.URL) bool {
	if u == nil || u.Scheme != "https" || u.User != nil || u.Opaque != "" || u.Fragment != "" || u.Port() != "" && u.Port() != "443" {
		return false
	}
	host := strings.ToLower(strings.TrimSuffix(u.Hostname(), "."))
	if !strings.Contains(host, ".") || net.ParseIP(host) != nil || strings.Contains(host, "%") {
		return false
	}
	for _, suffix := range []string{".local", ".localhost", ".home", ".internal", ".lan", ".arpa"} {
		if strings.HasSuffix(host, suffix) {
			return false
		}
	}
	return true
}

var reserved = func() []netip.Prefix {
	var out []netip.Prefix
	for _, cidr := range []string{"0.0.0.0/8", "100.64.0.0/10", "192.0.0.0/24", "192.0.2.0/24", "192.88.99.0/24",
		"198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "240.0.0.0/4", "2001::/23", "2001:db8::/32", "2002::/16"} {
		out = append(out, netip.MustParsePrefix(cidr))
	}
	return out
}()

func publicIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.Zone() != "" {
		return false
	}
	if ip.Is6() && ip.As16()[0]&0xe0 != 0x20 {
		return false
	}
	for _, special := range reserved {
		if special.Contains(ip) {
			return false
		}
	}
	return true
}

func publicDial(ctx context.Context, network, addr string) (net.Conn, error) {
	host, port, e := net.SplitHostPort(addr)
	if e != nil || port != "443" {
		return nil, ErrUnsafe
	}
	ips, e := net.DefaultResolver.LookupNetIP(ctx, "ip", host)
	if e != nil || len(ips) == 0 {
		return nil, ErrFetch
	}
	for _, ip := range ips {
		if !publicIP(ip) {
			return nil, ErrUnsafe
		}
	}
	d := net.Dialer{Timeout: 12 * time.Second}
	for _, ip := range ips {
		conn, err := d.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
		if err == nil {
			return conn, nil
		}
	}
	return nil, ErrFetch
}

func request(req *http.Request) (*http.Response, error) {
	if !publicURL(req.URL) {
		return nil, ErrUnsafe
	}
	client := http.Client{Timeout: 10 * time.Minute,
		Transport: &http.Transport{DialContext: publicDial, DisableCompression: true,
			DisableKeepAlives: true, MaxResponseHeaderBytes: 32768, ResponseHeaderTimeout: 30 * time.Second, TLSHandshakeTimeout: 12 * time.Second},
		CheckRedirect: func(next *http.Request, prior []*http.Request) error {
			if len(prior) > 4 || !publicURL(next.URL) {
				return ErrUnsafe
			}
			next.Header.Del("Referer")
			next.Header.Del("Authorization")
			next.Header.Del("Cookie")
			return nil
		},
	}
	return client.Do(req)
}

func verifiedFile(ctx context.Context, file, want string) bool {
	sum, err := digestFile(ctx, file, maxPayload)
	return err == nil && sum == want
}

// A partial is private to a particular reviewed recipe and SHA-256. Even a
// resumed response is verified in full before the payload is made available.
func fetch(ctx context.Context, get downloader, file, source, want string, capacity uint64) error {
	if !validHash(want) {
		return ErrIntegrity
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, source, nil)
	if err != nil || !publicURL(req.URL) {
		return ErrUnsafe
	}
	if capacity < reserve {
		return ErrSpace
	}
	f, e := os.OpenFile(file, os.O_CREATE|os.O_RDWR, 0600)
	if e != nil {
		return ErrUnsafe
	}
	defer f.Close()
	info, e := f.Stat()
	if e != nil || !info.Mode().IsRegular() || info.Size() > maxPayload {
		return ErrUnsafe
	}
	offset := info.Size()
	h := sha256.New()
	if offset > 0 {
		if _, e = io.Copy(h, cancelReader{ctx, f}); e != nil {
			return ErrFetch
		}
		if hex.EncodeToString(h.Sum(nil)) == want {
			return nil
		}
		req.Header.Set("Range", fmt.Sprintf("bytes=%d-", offset))
	}
	resp, e := get(req)
	if e != nil || resp == nil || resp.Body == nil {
		return ErrFetch
	}
	defer resp.Body.Close()
	total := resp.ContentLength
	switch resp.StatusCode {
	case http.StatusPartialContent:
		parts := strings.Split(resp.Header.Get("Content-Range"), "/")
		if len(parts) != 2 || offset <= 0 || total <= 0 {
			return ErrFetch
		}
		t, err := strconv.ParseInt(parts[1], 10, 64)
		if err != nil || t <= offset || t > maxPayload || t-offset != total || parts[0] != fmt.Sprintf("bytes %d-%d", offset, t-1) {
			return ErrFetch
		}
	case http.StatusOK:
		if e := f.Truncate(0); e != nil {
			return ErrSpace
		}
		if _, e = f.Seek(0, io.SeekStart); e != nil {
			return ErrUnsafe
		}
		offset = 0
		h.Reset()
	case http.StatusRequestedRangeNotSatisfiable:
		_ = f.Truncate(0)
		return ErrFetch
	default:
		return ErrFetch
	}
	limit := min(int64(maxPayload)-offset, int64(min(capacity-reserve, uint64(maxPayload))))
	if total > limit || total == 0 || limit <= 0 {
		return ErrSpace
	}
	n, e := io.Copy(io.MultiWriter(f, h), io.LimitReader(cancelReader{ctx, resp.Body}, limit+1))
	if e != nil || f.Sync() != nil || total >= 0 && n != total {
		return ErrFetch
	}
	if n > limit || hex.EncodeToString(h.Sum(nil)) != want {
		_ = f.Truncate(0)
		return ErrIntegrity
	}
	return nil
}

// An operator can supply an already-downloaded archive for the exact digest.
// The path is separate from registry data and is never interpreted as a URL.
func localDownload(name string) downloader {
	return func(req *http.Request) (*http.Response, error) {
		real, e := filepath.EvalSymlinks(name)
		if e != nil || real != name {
			return nil, ErrUnsafe
		}
		f, e := os.Open(name)
		if e != nil {
			return nil, ErrFetch
		}
		info, e := f.Stat()
		if e != nil || !info.Mode().IsRegular() || info.Size() > maxPayload {
			f.Close()
			return nil, ErrUnsafe
		}
		return &http.Response{Body: f, ContentLength: info.Size(), StatusCode: http.StatusOK}, nil
	}
}
