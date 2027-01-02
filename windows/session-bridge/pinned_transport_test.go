// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bufio"
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

type fixturePin struct {
	closed, deny                   atomic.Bool
	before, bound, auth            atomic.Int32
	beforeGate, bindGate, authGate *proofGate
}

func (f *fixturePin) BeforeDial() bool {
	f.beforeGate.pause(f.before.Add(1))
	return !f.closed.Load() && !f.deny.Load()
}
func (f *fixturePin) BindWatch(net.Conn) error {
	f.bindGate.pause(f.bound.Add(1))
	if f.closed.Load() || f.deny.Load() {
		return errContract
	}
	return nil
}
func (f *fixturePin) Authorize(net.Conn) bool {
	f.authGate.pause(f.auth.Add(1))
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

type proofGate struct {
	at               int32
	entered, release chan struct{}
	once             sync.Once
}

func newGate(t *testing.T, at int32) *proofGate {
	t.Helper()
	g := &proofGate{at: at, entered: make(chan struct{}), release: make(chan struct{})}
	t.Cleanup(g.unblock)
	return g
}
func (g *proofGate) pause(at int32) {
	if g != nil && at == g.at {
		close(g.entered)
		<-g.release
	}
}
func (g *proofGate) unblock() { g.once.Do(func() { close(g.release) }) }
func (g *proofGate) wait(t *testing.T) {
	t.Helper()
	select {
	case <-g.entered:
	case <-time.After(3 * time.Second):
		t.Fatal("proof never reached gate")
	}
}
func awaitTrue(t *testing.T, f func() bool) {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for !f() {
		if time.Now().After(deadline) {
			t.Fatal("stop/close intent hidden behind proof lock")
		}
		time.Sleep(time.Millisecond)
	}
}
func awaitErr(t *testing.T, done <-chan error) error {
	t.Helper()
	select {
	case err := <-done:
		return err
	case <-time.After(3 * time.Second):
		t.Fatal("operation did not settle")
		return nil
	}
}

func TestKnownStopWhileAuthorizeBlocks(t *testing.T) {
	for _, mode := range []string{"watch-close", "watch-EOF", "transport-close", "aux-close", "request-cancel", "watch-cancel"} {
		t.Run(mode, func(t *testing.T) {
			p, f, calls, servers := testPinned(t)
			wctx, wcancel := context.WithCancel(t.Context())
			defer wcancel()
			w, e := p.DialContext(wctx, "tcp", "local-tailscaled.sock:80")
			if e != nil {
				t.Fatal(e)
			}
			ws := <-servers
			defer ws.Close()
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			aux, e := p.DialContext(ctx, "tcp", "local-tailscaled.sock:80")
			if e != nil {
				t.Fatal(e)
			}
			as := <-servers
			defer as.Close()
			// Don't let a wrong implementation hang indefinitely in raw.Write.
			_ = aux.SetWriteDeadline(time.Now().Add(5 * time.Second))
			g := newGate(t, f.auth.Load()+1)
			f.authGate = g
			writeDone := make(chan error, 1)
			go func() {
				n, e := aux.Write([]byte("must not reach peer"))
				if n != 0 {
					writeDone <- errors.New("unexpected write")
					return
				}
				writeDone <- e
			}()
			g.wait(t)
			stopDone := make(chan error, 1)
			switch mode {
			case "watch-close":
				go func() { stopDone <- w.Close() }()
			case "watch-EOF":
				_ = ws.Close()
				go func() { var b [1]byte; _, e := w.Read(b[:]); stopDone <- e }()
			case "transport-close":
				go func() { pinnedHTTP(p).CloseIdleConnections(); stopDone <- nil }()
			case "aux-close":
				go func() { stopDone <- aux.Close() }()
			case "request-cancel":
				cancel()
			case "watch-cancel":
				wcancel()
			}
			if mode == "aux-close" {
				awaitTrue(t, aux.(*pinnedConn).closing.Load)
			} else {
				awaitTrue(t, p.stopping.Load)
			}
			g.unblock()
			if !errors.Is(awaitErr(t, writeDone), errContract) {
				t.Fatal("known stop did not deny write")
			}
			if mode == "watch-close" || mode == "watch-EOF" || mode == "transport-close" || mode == "aux-close" {
				_ = awaitErr(t, stopDone)
			}
			requireClosed(t, as)
			requireClosed(t, ws)
			if !f.closed.Load() {
				t.Fatal("provider not closed")
			}
			if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil || calls.Load() != 2 {
				t.Fatal("unexpected retry")
			}
		})
	}
}

func TestCancelDuringBeforeDialBindAndAuxAuthorize(t *testing.T) {
	for _, stage := range []string{"before", "bind", "aux-authorize"} {
		t.Run(stage, func(t *testing.T) {
			p, f, calls, servers := testPinned(t)
			var oldWatch net.Conn
			if stage == "aux-authorize" {
				_ = testDial(t, p)
				oldWatch = <-servers
				defer oldWatch.Close()
			}
			var g *proofGate
			switch stage {
			case "before":
				g = newGate(t, f.before.Load()+1)
				f.beforeGate = g
			case "bind":
				g = newGate(t, f.bound.Load()+1)
				f.bindGate = g
			case "aux-authorize":
				g = newGate(t, f.auth.Load()+1)
				f.authGate = g
			}
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			done := make(chan error, 1)
			go func() {
				c, e := p.DialContext(ctx, "tcp", "local-tailscaled.sock:80")
				if c != nil {
					_ = c.Close()
					done <- errors.New("unexpected candidate publication")
					return
				}
				done <- e
			}()
			g.wait(t)
			var candidate net.Conn
			if stage != "before" {
				candidate = <-servers
				defer candidate.Close()
			}
			cancel()
			awaitTrue(t, p.stopping.Load)
			g.unblock()
			if !errors.Is(awaitErr(t, done), errContract) {
				t.Fatal("invalid candidate was not denied")
			}
			want := int32(0)
			if stage == "bind" {
				want = 1
			}
			if stage == "aux-authorize" {
				want = 2
			}
			if calls.Load() != want {
				t.Fatalf("dial advanced after known stop, calls=%d", calls.Load())
			}
			if candidate != nil {
				requireClosed(t, candidate)
			}
			if oldWatch != nil {
				requireClosed(t, oldWatch)
			}
			if !f.closed.Load() {
				t.Fatal("provider remained live")
			}
			if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil || calls.Load() != want {
				t.Fatal("retry")
			}
		})
	}
}

func TestStopDuringRawDialClosesUnpublishedCandidate(t *testing.T) {
	f := &fixturePin{}
	entered, returned := make(chan struct{}), make(chan struct{})
	var release sync.Once
	unblock := func() { release.Do(func() { close(returned) }) }
	a, b := net.Pipe()
	defer b.Close()
	p := newTransportPin(f, func(ctx context.Context) (net.Conn, error) {
		close(entered)
		<-ctx.Done() // prove explicit stop interrupts an in-flight dial
		<-returned   // fixture may still return a late candidate
		return a, nil
	})
	t.Cleanup(func() { unblock(); p.halt() })
	done := make(chan error, 1)
	go func() { _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); done <- e }()
	select {
	case <-entered:
	case <-time.After(3 * time.Second):
		t.Fatal("dial did not enter")
	}
	halted := make(chan error, 1)
	go func() { p.halt(); halted <- nil }()
	awaitTrue(t, p.stopping.Load)
	unblock()
	if !errors.Is(awaitErr(t, done), errContract) {
		t.Fatal("late candidate not denied")
	}
	_ = awaitErr(t, halted)
	requireClosed(t, b)
	if f.bound.Load() != 0 || !f.closed.Load() {
		t.Fatal("stopped dial advanced into BindWatch")
	}
}

func TestHTTPOriginalRequestCancellationDuringAuthorize(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	_ = testDial(t, p)
	ws := <-servers
	defer ws.Close()
	// First Authorize approves the auxiliary dial; second is immediately
	// before the actual HTTP bytes.
	g := newGate(t, f.auth.Load()+2)
	f.authGate = g
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	req, e := http.NewRequestWithContext(ctx, http.MethodPost, "http://local-tailscaled.sock/synthetic", nil)
	if e != nil {
		t.Fatal(e)
	}
	done := make(chan error, 1)
	go func() {
		resp, e := pinnedHTTP(p).Do(req)
		if resp != nil {
			resp.Body.Close()
		}
		done <- e
	}()
	g.wait(t)
	as := <-servers
	defer as.Close()
	cancel()
	awaitTrue(t, p.stopping.Load)
	g.unblock()
	if awaitErr(t, done) == nil {
		t.Fatal("canceled HTTP mutation succeeded")
	}
	requireClosed(t, as)
	requireClosed(t, ws)
	if calls.Load() != 2 || !f.closed.Load() {
		t.Fatal("retry or live provider")
	}
}

func TestHTTPNormalAuxiliaryCompletionAndCancelKeepsWatch(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	_ = testDial(t, p)
	ws := <-servers
	defer ws.Close()
	client := pinnedHTTP(p)
	for i := 0; i < 24; i++ {
		ctx, cancel := context.WithCancel(t.Context())
		req, e := http.NewRequestWithContext(ctx, http.MethodGet, "http://local-tailscaled.sock/synthetic", nil)
		if e != nil {
			cancel()
			t.Fatal(e)
		}
		served := make(chan error, 1)
		go func() {
			select {
			case s := <-servers:
				defer s.Close()
				_ = s.SetDeadline(time.Now().Add(3 * time.Second))
				request, e := http.ReadRequest(bufio.NewReader(s))
				if e != nil {
					served <- e
					return
				}
				request.Body.Close()
				_, e = io.WriteString(s, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
				served <- e
			case <-time.After(3 * time.Second):
				served <- errors.New("no auxiliary dial")
			}
		}()
		resp, e := client.Do(req)
		if e != nil {
			cancel()
			t.Fatal(e)
		}
		b, e := io.ReadAll(resp.Body)
		_ = resp.Body.Close()
		cancel()
		if e != nil || string(b) != "ok" || awaitErr(t, served) != nil {
			t.Fatal("synthetic response failed")
		}
		if p.stopping.Load() || f.closed.Load() {
			t.Fatal("completed auxiliary request killed Watch")
		}
	}
	if calls.Load() != 25 || f.bound.Load() != 1 {
		t.Fatal("unexpected retry or new Watch")
	}
}

func TestHTTPWatchBodyClosePublishesBeforeProofLock(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	client := pinnedHTTP(p)
	result := make(chan *http.Response, 1)
	responseErr := make(chan error, 1)
	go func() {
		resp, e := client.Get("http://local-tailscaled.sock/synthetic-watch")
		result <- resp
		responseErr <- e
	}()
	var ws net.Conn
	select {
	case ws = <-servers:
	case <-time.After(3 * time.Second):
		t.Fatal("no watch dial")
	}
	defer ws.Close()
	_ = ws.SetDeadline(time.Now().Add(5 * time.Second))
	req, e := http.ReadRequest(bufio.NewReader(ws))
	if e != nil {
		t.Fatal(e)
	}
	req.Body.Close()
	if _, e = io.WriteString(ws, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"); e != nil {
		t.Fatal(e)
	}
	if awaitErr(t, responseErr) != nil {
		t.Fatal("watch response refused")
	}
	resp := <-result
	aux := testDial(t, p)
	as := <-servers
	defer as.Close()
	_ = aux.SetWriteDeadline(time.Now().Add(5 * time.Second))
	g := newGate(t, f.auth.Load()+1)
	f.authGate = g
	writeDone, closeDone := make(chan error, 1), make(chan error, 1)
	go func() { _, e := aux.Write([]byte("must not write")); writeDone <- e }()
	g.wait(t)
	go func() { closeDone <- resp.Body.Close() }()
	awaitTrue(t, p.stopping.Load)
	g.unblock()
	if !errors.Is(awaitErr(t, writeDone), errContract) {
		t.Fatal("known watch body close allowed write")
	}
	_ = awaitErr(t, closeDone)
	requireClosed(t, as)
	requireClosed(t, ws)
	if !f.closed.Load() || calls.Load() != 2 {
		t.Fatal("watch loss not sticky")
	}
}

func TestHTTPFramedWatchEndInvalidates(t *testing.T) {
	p, f, calls, servers := testPinned(t)
	served := make(chan error, 1)
	go func() {
		select {
		case s := <-servers:
			defer s.Close()
			_ = s.SetDeadline(time.Now().Add(3 * time.Second))
			request, e := http.ReadRequest(bufio.NewReader(s))
			if e != nil {
				served <- e
				return
			}
			request.Body.Close()
			_, e = io.WriteString(s, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")
			served <- e
		case <-time.After(3 * time.Second):
			served <- errors.New("no watch dial")
		}
	}()
	resp, e := pinnedHTTP(p).Get("http://local-tailscaled.sock/synthetic-watch")
	if e != nil {
		t.Fatal(e)
	}
	_, e = io.ReadAll(resp.Body)
	if e != nil || awaitErr(t, served) != nil {
		t.Fatal("framed response fixture failed")
	}
	if !p.stopping.Load() || !f.closed.Load() {
		t.Fatal("framed watch end not invalidated")
	}
	resp.Body.Close()
	if _, e := p.DialContext(t.Context(), "tcp", "local-tailscaled.sock:80"); e == nil || calls.Load() != 1 {
		t.Fatal("watch repin")
	}
}

func TestHTTPOriginalRequestCancelBeforeActualDial(t *testing.T) {
	p, f, calls, _ := testPinned(t)
	g := newGate(t, 1)
	f.beforeGate = g
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	req, e := http.NewRequestWithContext(ctx, http.MethodGet, "http://local-tailscaled.sock/synthetic", nil)
	if e != nil {
		t.Fatal(e)
	}
	done := make(chan error, 1)
	go func() {
		resp, e := pinnedHTTP(p).Do(req)
		if resp != nil {
			resp.Body.Close()
		}
		done <- e
	}()
	g.wait(t)
	cancel()
	awaitTrue(t, p.stopping.Load)
	g.unblock()
	if awaitErr(t, done) == nil || calls.Load() != 0 || f.bound.Load() != 0 || !f.closed.Load() {
		t.Fatal("canceled request nevertheless opened pipe")
	}
}
