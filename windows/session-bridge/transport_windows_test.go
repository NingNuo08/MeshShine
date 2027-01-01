//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"fmt"
	"github.com/tailscale/go-winio"
	"net"
	"os"
	"sync/atomic"
	"tailscale.com/safesocket"
	"testing"
	"time"
)

// Explicitly opt into passive Windows metadata only. No pipe connection,
// service action, LocalAPI request or peer probe is performed.
func TestPassiveServicePin(t *testing.T) {
	if os.Getenv("MESHSHINE_TEST_PASSIVE_SERVICE") != "1" {
		t.Skip("requires installed official service; passive only")
	}
	p, err := newServicePin()
	if err != nil {
		t.Fatalf("could not verify running official service process: %v", err)
	}
	if !p.check() {
		t.Fatal("service changed during passive verification")
	}
}

// Real ordinary-user, overlapped, synthetic named pipes; never Tailscale.
func TestPipeIdentityAndLiveness(t *testing.T) {
	name := fmt.Sprintf("\\\\.\\pipe\\MeshShine.Fixture.%d.%d", os.Getpid(), time.Now().UnixNano())
	listener, err := winio.ListenPipe(name, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	accepted := make(chan net.Conn, 2)
	go func() {
		for i := 0; i < 2; i++ {
			c, e := listener.Accept()
			if e != nil {
				return
			}
			accepted <- c
		}
	}()
	ctx, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	open := func() (net.Conn, net.Conn) {
		c, e := safesocket.ConnectContext(ctx, name)
		if e != nil {
			t.Fatal(e)
		}
		select {
		case server := <-accepted:
			return c, server
		case <-ctx.Done():
			c.Close()
			t.Fatal("fixture accept timed out")
			return nil, nil
		}
	}
	original, server := open()
	defer original.Close()
	defer server.Close()
	pid, ok := pipePID(original)
	if !ok || pid != uint32(os.Getpid()) || !pipeAlive(original) {
		t.Fatal("synthetic server PID/liveness")
	}
	var observed atomic.Uint32
	observed.Store(pid)
	pin := &servicePin{pid: pid, readPID: func() (uint32, error) { return observed.Load(), nil }}
	watch, e := pin.bind(original)
	if e != nil {
		t.Fatal("initial bind")
	}
	defer watch.Close()
	pending := make(chan struct{})
	go func() { var b [1]byte; watch.Read(b[:]); close(pending) }()
	verified := make(chan bool, 1)
	go func() { verified <- pin.check() }()
	select {
	case ok := <-verified:
		if !ok {
			t.Fatal("peek while asynchronous read")
		}
	case <-time.After(time.Second):
		t.Fatal("peek blocked on pending read")
	}
	second, server2 := open()
	defer second.Close()
	defer server2.Close()
	bound, e := pin.bind(second)
	if e != nil {
		t.Fatal("same live watch allowed")
	}
	defer bound.Close()
	observed.Store(pid + 1)
	if pin.check() {
		t.Fatal("service restart permitted")
	}
	if _, e := bound.Write([]byte("not sent")); e == nil {
		t.Fatal("short request sent after service restart")
	}
	observed.Store(pid)
	server.Close()
	select {
	case <-pending:
	case <-time.After(time.Second):
		t.Fatal("closed watch did not EOF")
	}
	if pin.check() {
		t.Fatal("dead original watch accepted")
	}
	if _, e := bound.Write([]byte("not sent")); e == nil {
		t.Fatal("short request sent after watch EOF")
	}
}
