//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"fmt"
	"github.com/tailscale/go-winio"
	"golang.org/x/sys/windows"
	"net"
	"os"
	"tailscale.com/safesocket"
	"testing"
	"time"
)

// Real ordinary-user synthetic named pipe, not Tailscale. Compiled on
// Linux only; the actual Windows fixture is for later isolated execution.
func TestSyntheticNativePipeTransport(t *testing.T) {
	name := fmt.Sprintf("\\\\.\\pipe\\MeshShine.Fixture.%d.%d", os.Getpid(), time.Now().UnixNano())
	l, e := winio.ListenPipe(name, nil)
	if e != nil {
		t.Fatal(e)
	}
	defer l.Close()
	accepted := make(chan net.Conn, 2)
	go func() {
		for i := 0; i < 2; i++ {
			c, e := l.Accept()
			if e != nil {
				return
			}
			accepted <- c
		}
	}()
	ctx, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	f := &fixturePin{}
	p := newTransportPin(f, func(ctx context.Context) (net.Conn, error) { return safesocket.ConnectContext(ctx, name) })
	defer p.halt()
	w, e := p.DialContext(ctx, "tcp", "local-tailscaled.sock:80")
	if e != nil {
		t.Fatal(e)
	}
	var server net.Conn
	select {
	case server = <-accepted:
	case <-ctx.Done():
		t.Fatal("fixture timeout")
	}
	defer server.Close()
	raw := w.(*pinnedConn).Conn
	fd, ok := raw.(interface{ Fd() uintptr })
	if !ok {
		t.Fatal("no pipe handle")
	}
	var pid uint32
	if windows.GetNamedPipeServerProcessId(windows.Handle(fd.Fd()), &pid) != nil || pid != uint32(os.Getpid()) {
		t.Fatal("fixture pipe PID")
	}
	c, e := p.DialContext(ctx, "tcp", "local-tailscaled.sock:80")
	if e != nil {
		t.Fatal(e)
	}
	var aux net.Conn
	select {
	case aux = <-accepted:
	case <-ctx.Done():
		t.Fatal("fixture timeout")
	}
	defer aux.Close()
	defer c.Close()
	server.Close()
	var b [1]byte
	if _, e = w.Read(b[:]); e == nil {
		t.Fatal("expected EOF")
	}
	if !f.closed.Load() {
		t.Fatal("provider not closed")
	}
	if _, e = c.Write([]byte("not sent")); e == nil {
		t.Fatal("aux write after EOF")
	}
}
