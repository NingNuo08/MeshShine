// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"sync"
	"sync/atomic"
	"time"
)

// Provider never dials and never sends bytes; all raw conn ownership stays here.
type identityPin interface {
	BeforeDial() bool
	BindWatch(net.Conn) error
	Authorize(net.Conn) bool
	Close()
}
type transportPin struct {
	mu       sync.Mutex
	proof    identityPin
	dial     func(context.Context) (net.Conn, error)
	stopping atomic.Bool // publish loss before waiting for a long proof under mu
	stopCtx  context.Context
	stopDial context.CancelFunc
	closed   bool // protected by mu
	watch    *pinnedConn
	live     map[*pinnedConn]bool
}
type pinnedConn struct {
	net.Conn
	pin     *transportPin
	watch   bool
	life    *requestLifetime // original HTTP request, not a detached dial
	stopReq func() bool
	closing atomic.Bool // close/cancel intent, published before acquiring pin.mu
	closed  bool        // protected by pin.mu; only raw Conn.Read and Write may block
}

// net/http intentionally detaches cancellation when calling DialContext;
// preserve the original request context in its retained context values.
type requestContextKey struct{}

type requestLifetime struct {
	ctx   context.Context
	done  atomic.Bool // normal HTTP response EOF or explicit successful Body.Close
	watch atomic.Bool
}

func (l *requestLifetime) canceled() bool { return !l.done.Load() && l.ctx.Err() != nil }
func (l *requestLifetime) complete() {
	if l.ctx.Err() == nil {
		l.done.Store(true)
	}
}

// HTTP can finish/close the response before its asynchronous raw auxiliary
// Close reaches us. A caller's deferred cancel after that observed completion
// must not invalidate the still-legitimate original Watch.
type pinnedResponseBody struct {
	io.ReadCloser
	life *requestLifetime
	pin  *transportPin
}

func (b *pinnedResponseBody) Read(p []byte) (int, error) {
	n, e := b.ReadCloser.Read(p)
	if e != nil && b.life.watch.Load() {
		// HTTP framing can end the watch without a raw pipe EOF yet.
		b.pin.halt()
	} else if errors.Is(e, io.EOF) {
		b.life.complete()
	}
	return n, e
}
func (b *pinnedResponseBody) Close() error {
	if b.life.watch.Load() {
		// Stop before the underlying HTTP body can block on raw Close.
		b.pin.halt()
	}
	e := b.ReadCloser.Close()
	if e == nil {
		b.life.complete()
	}
	return e
}

func newTransportPin(p identityPin, dial func(context.Context) (net.Conn, error)) *transportPin {
	ctx, cancel := context.WithCancel(context.Background())
	return &transportPin{proof: p, dial: dial, stopCtx: ctx, stopDial: cancel, live: map[*pinnedConn]bool{}}
}
func (p *transportPin) markStopping() {
	p.stopping.Store(true)
	p.stopDial()
}
func (p *transportPin) haltLocked() {
	p.markStopping()
	if p.closed {
		return
	}
	p.closed = true
	p.proof.Close()
	for c := range p.live {
		c.closing.Store(true)
		c.stopReq()
		c.closed = true
		_ = c.Conn.Close()
	}
	clear(p.live)
}
func (p *transportPin) halt() {
	p.markStopping()
	p.mu.Lock()
	defer p.mu.Unlock()
	p.haltLocked()
}
func (p *transportPin) stopped(c *pinnedConn, other context.Context) bool {
	return p.stopping.Load() || c.closing.Load() || c.life.done.Load() || c.life.ctx.Err() != nil || other != nil && other.Err() != nil
}
func (p *transportPin) watchContextLocked() context.Context {
	if p.watch == nil {
		return nil
	}
	return p.watch.life.ctx
}
func (p *transportPin) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	life := &requestLifetime{ctx: ctx}
	if orig, ok := ctx.Value(requestContextKey{}).(*requestLifetime); ok {
		life = orig
	}
	reqCtx := life.ctx
	c := &pinnedConn{pin: p, life: life}
	// Cancellation is observable without waiting for pin.mu. Unregister on
	// normal auxiliary close, so cancellation after completion is harmless.
	c.stopReq = context.AfterFunc(reqCtx, func() {
		if !life.done.Load() && c.closing.CompareAndSwap(false, true) {
			p.halt()
		}
	})
	p.mu.Lock()
	defer p.mu.Unlock()
	ok := false
	defer func() {
		if !ok {
			p.markStopping()
			c.closing.Store(true)
			c.stopReq()
			if c.Conn != nil {
				_ = c.Conn.Close()
			}
			p.haltLocked()
		}
	}()
	watchCtx := p.watchContextLocked()
	stopped := func() bool { return p.closed || p.stopped(c, ctx) || watchCtx != nil && watchCtx.Err() != nil }
	if stopped() || network != "tcp" || address != "local-tailscaled.sock:80" || !p.proof.BeforeDial() || stopped() {
		return nil, errContract
	}
	// Make the actual dial honor the original request, the transport's
	// temporary dial context, and session stop. No new dial on known loss.
	dialCtx, cancel := context.WithCancel(reqCtx)
	stopDial := context.AfterFunc(ctx, cancel)
	stopSession := context.AfterFunc(p.stopCtx, cancel)
	defer func() { stopDial(); stopSession(); cancel() }()
	if stopped() || dialCtx.Err() != nil {
		return nil, errContract
	}
	raw, err := p.dial(dialCtx)
	c.Conn = raw
	if err != nil || raw == nil || stopped() || dialCtx.Err() != nil {
		return nil, errContract
	}
	c.watch = p.watch == nil
	if c.watch {
		if stopped() || p.proof.BindWatch(raw) != nil || stopped() {
			return nil, errContract
		}
	} else if stopped() || !p.proof.Authorize(raw) || stopped() {
		return nil, errContract
	}
	if stopped() {
		return nil, errContract
	}
	if c.watch {
		c.life.watch.Store(true)
		p.watch = c
	}
	p.live[c] = true
	ok = true
	return c, nil
}
func (c *pinnedConn) Write(b []byte) (int, error) {
	p := c.pin
	p.mu.Lock()
	watchCtx := p.watchContextLocked()
	if p.closed || c.closed || p.stopped(c, watchCtx) || !p.proof.Authorize(c.Conn) || p.stopped(c, watchCtx) {
		p.haltLocked()
		p.mu.Unlock()
		return 0, errContract
	}
	// Raw Close remains serialized with handle inspection. Cancellation or
	// Watch loss during slow Authorize is seen even while halt waits for mu.
	p.mu.Unlock()
	if p.stopped(c, watchCtx) {
		p.halt()
		return 0, errContract
	}
	// The final atomic check cannot be made atomic with an OS write. A
	// simultaneous stop after this check may fail or race with that write;
	// the mutation outcome must remain unknown, with no implicit retry.
	n, e := c.Conn.Write(b)
	if e != nil || n != len(b) {
		p.halt()
		if e == nil {
			e = io.ErrShortWrite
		}
	}
	return n, e
}
func (c *pinnedConn) Read(b []byte) (int, error) {
	n, e := c.Conn.Read(b)
	// Watch EOF is session loss. Auxiliary EOF is a normal HTTP response
	// boundary when connection-close framing is used; non-EOF error loses
	// the watch too, leaving a possibly applied request unknown.
	if e != nil && (c.watch || !errors.Is(e, io.EOF)) {
		c.pin.halt()
	}
	return n, e
}
func (c *pinnedConn) Close() error {
	p := c.pin
	c.closing.Store(true)
	if c.watch {
		// Publish before waiting for the lock, not inside haltLocked.
		p.halt()
		return nil
	}
	if c.life.canceled() {
		p.halt()
		return nil
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if c.closed {
		return nil
	}
	c.stopReq()
	c.closed = true
	delete(p.live, c)
	return c.Conn.Close()
}

type pinnedRoundTripper struct {
	*http.Transport
	pin *transportPin
}

func (r *pinnedRoundTripper) RoundTrip(req *http.Request) (*http.Response, error) {
	ctx := req.Context()
	if ctx.Err() != nil {
		r.pin.halt()
		return nil, errContract
	}
	life := &requestLifetime{ctx: ctx}
	resp, err := r.Transport.RoundTrip(req.WithContext(context.WithValue(ctx, requestContextKey{}, life)))
	if err != nil && ctx.Err() != nil {
		r.pin.halt()
	}
	if err == nil && resp != nil && resp.Body != nil {
		resp.Body = &pinnedResponseBody{ReadCloser: resp.Body, life: life, pin: r.pin}
	}
	return resp, err
}
func (r *pinnedRoundTripper) CloseIdleConnections() { r.pin.halt(); r.Transport.CloseIdleConnections() }
func pinnedHTTP(pin *transportPin) *http.Client {
	t := &http.Transport{Proxy: nil, DialContext: pin.DialContext, DisableKeepAlives: true, DisableCompression: true, ResponseHeaderTimeout: 5 * time.Second, MaxResponseHeaderBytes: 16 << 10, MaxConnsPerHost: 2}
	return &http.Client{Transport: &pinnedRoundTripper{t, pin}, CheckRedirect: func(*http.Request, []*http.Request) error { return errors.New("redirect refused") }}
}
