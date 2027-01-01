// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net"
	"net/netip"
	"runtime"
	"sync/atomic"
	"testing"
	"time"
)

// Synthetic TCP only; neither case inspects host routes, interfaces, or the real Tailscale daemon.
func TestIdleAuthenticatedClientTimesOut(t *testing.T) {
	l := limits{8192, 20}
	p, ln, _, ch := start(t, l)
	c := dial(t, p, ln.Addr().String())
	defer c.Close()
	header(t, c, p.token, l)
	var yes [9]byte
	if _, e := io.ReadFull(c, yes[:]); e != nil {
		t.Fatal("pairing")
	}
	select {
	case e := <-ch:
		if e == nil {
			t.Fatal("idle session reported success")
		}
	case <-time.After(3 * time.Second):
		t.Fatal("hard phase deadline missed")
	}
}
func TestObservedRouteChangeWhileReceiving(t *testing.T) {
	ln, e := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if e != nil {
		t.Fatal(e)
	}
	ip := netip.MustParseAddr("127.0.0.1")
	p, e := newPair(ip)
	if e != nil {
		t.Fatal(e)
	}
	var changed atomic.Bool
	g := func(context.Context) (identity, error) {
		v := fakeID
		if changed.Load() {
			v.path = "changed"
		}
		return v, nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	end := make(chan error, 1)
	l := limits{4096, 4000}
	go func() { end <- serve(ctx, ln, p, ip, l, g, fakeID) }()
	c := dial(t, p, ln.Addr().String())
	defer c.Close()
	header(t, c, p.token, l)
	var yes [9]byte
	if _, e := io.ReadFull(c, yes[:]); e != nil {
		t.Fatal("pairing")
	}
	changed.Store(true)
	select {
	case e := <-end:
		if e == nil {
			t.Fatal("changed route reported success")
		}
	case <-time.After(2 * time.Second):
		t.Fatal("change not observed")
	}
}
func TestOtherSourceDeniedBeforeTLS(t *testing.T) {
	ln, e := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if e != nil {
		t.Fatal(e)
	}
	ip := netip.MustParseAddr("127.0.0.1")
	p, e := newPair(ip)
	if e != nil {
		t.Fatal(e)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	end := make(chan error, 1)
	go func() {
		end <- serve(ctx, ln, p, netip.MustParseAddr("127.0.0.2"), limits{4096, 200}, mockGuard, fakeID)
	}()
	c, e := net.DialTimeout("tcp4", ln.Addr().String(), time.Second)
	if e != nil {
		t.Fatal(e)
	}
	_ = c.SetReadDeadline(time.Now().Add(time.Second))
	var v [1]byte
	_, e = c.Read(v[:])
	c.Close()
	if e == nil {
		t.Fatal("unselected source admitted")
	}
	if n, ok := e.(net.Error); ok && n.Timeout() {
		t.Fatal("unselected source held open")
	}
	cancel()
	if <-end == nil {
		t.Fatal("wrong source count as result")
	}
}

func TestReceiverPreviewPlatformGuard(t *testing.T) {
	for _, goos := range []string{"windows", "darwin", "freebsd", "android", "unknown"} {
		if receiverPlatformAllowed(goos) {
			t.Fatal("unreviewed receiver platform enabled")
		}
	}
	if !receiverPlatformAllowed("linux") {
		t.Fatal("Linux receiver unintentionally disabled")
	}
	if runtime.GOOS == "linux" {
		return
	}
	// Call the exact entry point and second-level guard with otherwise valid args, but
	// an invocation context/path that may never launch a subprocess on unsupported systems.
	var b bytes.Buffer
	if e := run([]string{"--listen-ip", "100.64.0.10", "--peer-ip", "100.64.0.11", "--port", "42420"}, &b, true); !errors.Is(e, errPlatform) || b.Len() != 0 {
		t.Fatal("unsupported entry point permits work")
	}
	if _, e := cliGuard("do-not-run", syntheticSelf, syntheticPeer)(context.Background()); !errors.Is(e, errPlatform) {
		t.Fatal("unsupported platform guard permits subprocess")
	}
}
