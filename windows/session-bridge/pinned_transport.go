// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"sync"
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
	mu     sync.Mutex
	proof  identityPin
	dial   func(context.Context) (net.Conn, error)
	closed bool
	watch  *pinnedConn
	live   map[*pinnedConn]bool
}
type pinnedConn struct {
	net.Conn
	pin    *transportPin
	watch  bool
	closed bool // protected by pin.mu; only raw Conn.Read and Write may block
}

func newTransportPin(p identityPin, dial func(context.Context) (net.Conn, error)) *transportPin {
	return &transportPin{proof: p, dial: dial, live: map[*pinnedConn]bool{}}
}
func (p *transportPin) haltLocked() {
	if p.closed {
		return
	}
	p.closed = true
	p.proof.Close()
	for c := range p.live {
		c.closed = true
		_ = c.Conn.Close()
	}
	clear(p.live)
}
func (p *transportPin) halt() { p.mu.Lock(); defer p.mu.Unlock(); p.haltLocked() }
func (p *transportPin) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || ctx.Err() != nil || network != "tcp" || address != "local-tailscaled.sock:80" || !p.proof.BeforeDial() {
		p.haltLocked()
		return nil, errContract
	}
	raw, err := p.dial(ctx)
	if err != nil || raw == nil || ctx.Err() != nil {
		if raw != nil {
			_ = raw.Close()
		}
		p.haltLocked()
		return nil, errContract
	}
	c := &pinnedConn{Conn: raw, pin: p, watch: p.watch == nil}
	if c.watch {
		if p.proof.BindWatch(raw) != nil {
			_ = raw.Close()
			p.haltLocked()
			return nil, errContract
		}
		p.watch = c
	} else if !p.proof.Authorize(raw) {
		_ = raw.Close()
		p.haltLocked()
		return nil, errContract
	}
	p.live[c] = true
	return c, nil
}
func (c *pinnedConn) Write(b []byte) (int, error) {
	p := c.pin
	p.mu.Lock()
	if p.closed || c.closed || !p.proof.Authorize(c.Conn) {
		p.haltLocked()
		p.mu.Unlock()
		return 0, errContract
	}
	// Raw Close is serialized with handle inspection. After releasing the
	// lock cancellation can close the connection, causing an ordinary
	// write failure; never use a replaced handle or retry through another pipe.
	p.mu.Unlock()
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
	p.mu.Lock()
	defer p.mu.Unlock()
	if c.closed {
		return nil
	}
	if c.watch {
		p.haltLocked()
		return nil
	}
	c.closed = true
	delete(p.live, c)
	return c.Conn.Close()
}

type pinnedRoundTripper struct {
	*http.Transport
	pin *transportPin
}

func (r *pinnedRoundTripper) CloseIdleConnections() { r.pin.halt(); r.Transport.CloseIdleConnections() }
func pinnedHTTP(pin *transportPin) *http.Client {
	t := &http.Transport{Proxy: nil, DialContext: pin.DialContext, DisableKeepAlives: true, DisableCompression: true, ResponseHeaderTimeout: 5 * time.Second, MaxResponseHeaderBytes: 16 << 10, MaxConnsPerHost: 2}
	return &http.Client{Transport: &pinnedRoundTripper{t, pin}, CheckRedirect: func(*http.Request, []*http.Request) error { return errors.New("redirect refused") }}
}
