//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"errors"
	"golang.org/x/sys/windows"
	"net"
	"net/http"
	"os/user"
	"sync"
	"time"
	"unsafe"

	"tailscale.com/paths"
	"tailscale.com/safesocket"
	_ "tailscale.com/util/syspolicy" // official machine + current-user policy stores
	"tailscale.com/util/syspolicy/pkey"
	"tailscale.com/util/syspolicy/policyclient"
	"tailscale.com/util/syspolicy/ptype"
)

// Bind the whole short-lived bridge process to the same official service
// process. A restart must never turn status/ping into the first request of a
// different service instance while the watch reader is still draining EOF.
type servicePin struct {
	mu      sync.Mutex
	pid     uint32
	readPID func() (uint32, error)
	watch   *pinnedConn
	closed  bool
}
type pinnedConn struct {
	net.Conn
	pin     *servicePin
	isWatch bool
}

func servicePID() (uint32, error) {
	manager, err := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if err != nil {
		return 0, err
	}
	defer windows.CloseServiceHandle(manager)
	name, _ := windows.UTF16PtrFromString("Tailscale")
	svc, err := windows.OpenService(manager, name, windows.SERVICE_QUERY_STATUS)
	if err != nil {
		return 0, err
	}
	defer windows.CloseServiceHandle(svc)
	var st windows.SERVICE_STATUS_PROCESS
	var needed uint32
	if err := windows.QueryServiceStatusEx(svc, windows.SC_STATUS_PROCESS_INFO, (*byte)(unsafe.Pointer(&st)), uint32(unsafe.Sizeof(st)), &needed); err != nil {
		return 0, err
	}
	if st.CurrentState != windows.SERVICE_RUNNING || st.ProcessId == 0 {
		return 0, errContract
	}
	return st.ProcessId, nil
}
func newServicePin() (*servicePin, error) {
	pid, err := servicePID()
	if err != nil {
		return nil, err
	}
	// No opening the LocalSystem process or querying privileged handles:
	// ordinary Windows users may not have that right. SCM and the protected
	// pipe server PID are sufficient in conjunction with watch liveness.
	return &servicePin{pid: pid, readPID: servicePID}, nil
}

var peekNamedPipe = windows.NewLazySystemDLL("kernel32.dll").NewProc("PeekNamedPipe")

func pipePID(c net.Conn) (uint32, bool) {
	pipe, ok := c.(interface{ Fd() uintptr })
	if !ok {
		return 0, false
	}
	var server uint32
	if err := windows.GetNamedPipeServerProcessId(windows.Handle(pipe.Fd()), &server); err != nil {
		return 0, false
	}
	return server, server != 0
}
func pipeAlive(c net.Conn) bool {
	pipe, ok := c.(interface{ Fd() uintptr })
	if !ok {
		return false
	}
	// This is the actual already-held OVERLAPPED watch pipe. Peek consumes
	// no bytes; it fails after disconnect, including a server PID reuse.
	var available uint32
	r, _, _ := peekNamedPipe.Call(pipe.Fd(), 0, 0, 0, uintptr(unsafe.Pointer(&available)), 0)
	return r != 0
}
func (p *servicePin) validLocked() bool {
	if p.closed {
		return false
	}
	if p.readPID == nil {
		return false
	}
	current, err := p.readPID()
	if err != nil || current != p.pid {
		return false
	}
	return p.watch == nil || pipeAlive(p.watch.Conn)
}
func (p *servicePin) check() bool { p.mu.Lock(); defer p.mu.Unlock(); return p.validLocked() }
func (p *servicePin) bind(c net.Conn) (net.Conn, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if !p.validLocked() {
		return nil, errContract
	}
	id, ok := pipePID(c)
	if !ok || id != p.pid {
		return nil, errContract
	}
	out := &pinnedConn{Conn: c, pin: p, isWatch: p.watch == nil}
	// The first and only initial dial is WatchIPNBus. Until it is
	// established no other caller can issue an auxiliary request.
	if out.isWatch {
		p.watch = out
	}
	return out, nil
}
func (c *pinnedConn) Write(b []byte) (int, error) {
	// Reverify immediately before sending any short HTTP request, not just
	// before opening its separate pipe. Closing the watch invalidates all.
	if !c.pin.check() {
		return 0, errContract
	}
	return c.Conn.Write(b)
}
func (c *pinnedConn) Close() error {
	if c.isWatch {
		c.pin.mu.Lock()
		c.pin.closed = true
		c.pin.mu.Unlock()
	}
	return c.Conn.Close()
}

// Official safesocket uses the Windows identification impersonation level,
// preserving the caller's OS token for the daemon's own access decision.
// We use the pinned LocalAPI WatchIPNBus contract through a bounded custom
// HTTP reader rather than local.Client's unbounded event decoder or automatic
// dev-pipe fallback. No TCP, proxy, redirect or caller-selected socket.
func officialHTTP() (*http.Client, error) {
	const protected = "\\\\.\\pipe\\ProtectedPrefix\\Administrators\\Tailscale\\tailscaled"
	if paths.DefaultTailscaledSocket() != protected {
		return nil, errContract
	}
	u, err := user.Current()
	if err != nil || u.Uid == "" || u.Uid == "S-1-5-18" {
		return nil, errContract
	}
	pin, err := newServicePin()
	if err != nil {
		return nil, err
	}
	t := &http.Transport{
		Proxy: nil,
		DialContext: func(ctx context.Context, network, address string) (net.Conn, error) {
			if address != "local-tailscaled.sock:80" || ctx.Err() != nil || !pin.check() {
				return nil, errContract
			}
			// Explicit official protected pipe only. No per-user dev fallback.
			conn, err := safesocket.ConnectContext(ctx, protected)
			if err != nil {
				return nil, err
			}
			bound, err := pin.bind(conn)
			if err != nil {
				conn.Close()
				return nil, err
			}
			return bound, nil
		},
		DisableKeepAlives: true, DisableCompression: true,
		ResponseHeaderTimeout: 5 * time.Second, MaxResponseHeaderBytes: 16 << 10,
		MaxConnsPerHost: 2,
	}
	return &http.Client{
		Transport:     t,
		CheckRedirect: func(*http.Request, []*http.Request) error { return errors.New("redirect refused") },
	}, nil
}

func officialPolicy() localPolicy {
	// Fail closed if the actual platform policy reader is missing or returns
	// an error. A preview must not bypass a visibility restriction.
	p := policyclient.Get()
	if _, noop := p.(policyclient.NoPolicyClient); noop {
		return localPolicy{}
	}
	snapshot, err := p.GetPolicySnapshot("")
	if err != nil || snapshot == nil {
		return localPolicy{}
	}
	h, err := p.GetBoolean(pkey.HideWindowedUI, false)
	if err != nil || h {
		return localPolicy{}
	}
	vis, err := p.GetVisibility(pkey.NetworkDevicesVisibility)
	if err != nil || vis != ptype.VisibleByPolicy {
		return localPolicy{}
	}
	hidden, err := p.GetStringArray(pkey.HiddenNetworkDevices, nil)
	// This first implementation cannot safely map all hidden categories.
	if err != nil || len(hidden) > 0 {
		return localPolicy{}
	}
	exit, err := p.GetVisibility(pkey.ExitNodeMenuVisibility)
	if err != nil {
		return localPolicy{}
	}
	return localPolicy{allow: true, showExit: exit == ptype.VisibleByPolicy}
}
