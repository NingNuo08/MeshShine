// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"errors"
	"io"
	"net"
	"sync/atomic"
	"testing"
	"time"
)

type fixturePin struct {
	closed, deny        atomic.Bool
	before, bound, auth atomic.Int32
}

func (f *fixturePin) BeforeDial() bool { f.before.Add(1); return !f.closed.Load() && !f.deny.Load() }
func (f *fixturePin) BindWatch(net.Conn) error {
	f.bound.Add(1)
	if f.closed.Load() || f.deny.Load() {
		return errContract
	}
	return nil
}
func (f *fixturePin) Authorize(net.Conn) bool {
	f.auth.Add(1)
	return !f.closed.Load() && !f.deny.Load()
}
func (f *fixturePin) Close() { f.closed.Store(true) }

func testPinned(t *testing.T) (*transportPin, *fixturePin, *atomic.Int32, chan net.Conn) {
	t.Helper()
	f := &fixturePin{}
	calls := &atomic.Int32{}
	server := make(chan net.Conn, 8)
	p := newTransportPin(f, func(context.Context) (net.Conn, error) { calls.Add(1); a, b := net.Pipe(); server <- b; return a, nil })
	t.Cleanup(func() {
		p.halt()
		close(server)
		for b := range server {
			b.Close()
		}
	})
	return p, f, calls, server
}
func testDial(t *testing.T, p *transportPin) net.Conn {
	t.Helper()
	c, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80")
	if e != nil {
		t.Fatal(e)
	}
	return c
}
func requireClosed(t *testing.T, c net.Conn) {
	t.Helper()
	_ = c.SetReadDeadline(time.Now().Add(300 * time.Millisecond))
	var b [1]byte
	_, e := c.Read(b[:])
	if !errors.Is(e, io.EOF) && !errors.Is(e, io.ErrClosedPipe) {
		t.Fatalf("not closed: %v", e)
	}
}
func TestTransportOriginalWatchAndAux(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	w := testDial(t, p)
	ws := <-servers
	defer ws.Close()
	c := testDial(t, p)
	cs := <-servers
	defer cs.Close()
	if f.bound.Load() != 1 || f.before.Load() != 2 || calls.Load() != 2 {
		t.Fatal("one watch")
	}
	done := make(chan string, 1)
	go func() {
		b := make([]byte, 1)
		_, e := cs.Read(b)
		if e != nil {
			done <- ""
			return
		}
		done <- string(b)
	}()
	if n, e := c.Write([]byte("x")); e != nil || n != 1 || <-done != "x" {
		t.Fatal("authorized short request")
	}
	if f.auth.Load() < 2 {
		t.Fatal("missing before write")
	}
	// Normal auxiliary close does not end original Watch.
	c.Close()
	requireClosed(t, cs)
	n := testDial(t, p)
	ns := <-servers
	defer ns.Close()
	defer n.Close()
	f.deny.Store(true)
	if _, e := n.Write([]byte("never")); e == nil {
		t.Fatal("denied bytes")
	}
	requireClosed(t, ns)
	requireClosed(t, ws)
	if !f.closed.Load() {
		t.Fatal("provider still open")
	}
	if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil || calls.Load() != 3 {
		t.Fatal("redial")
	}
	_ = w.Close()
}
func TestWatchEOFKillsAuxAndProvider(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	w := testDial(t, p)
	ws := <-servers
	a := testDial(t, p)
	as := <-servers
	defer as.Close()
	defer a.Close()
	ws.Close()
	var b [1]byte
	if _, e := w.Read(b[:]); e == nil {
		t.Fatal("expected eof")
	}
	requireClosed(t, as)
	if !f.closed.Load() {
		t.Fatal("provider live after EOF")
	}
	if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil || calls.Load() != 2 {
		t.Fatal("retry")
	}
}
func TestProviderDialFailureSticky(t *testing.T) {
	f := &fixturePin{}
	calls := 0
	p := newTransportPin(f, func(context.Context) (net.Conn, error) { calls++; return nil, io.ErrUnexpectedEOF })
	for i := 0; i < 2; i++ {
		if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil {
			t.Fatal("failed dial accepted")
		}
	}
	if calls != 1 || !f.closed.Load() {
		t.Fatal("dial retry")
	}
}
func TestTransportRejectsOtherHostAndClose(t *testing.T) {
	p, f, calls, _ := testPinned(t)
	if _, e := p.DialContext(t.Context(), "tcp", "other:80"); e == nil || calls.Load() != 0 || !f.closed.Load() {
		t.Fatal("other host")
	}
	p2, f2, _, servers := testPinned(t)
	w := testDial(t, p2)
	ws := <-servers
	defer ws.Close()
	pinnedHTTP(p2).CloseIdleConnections()
	requireClosed(t, ws)
	if !f2.closed.Load() {
		t.Fatal("close not propagated")
	}
	_ = w.Close()
}
