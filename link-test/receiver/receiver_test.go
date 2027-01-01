// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

var syntheticSelf = netip.MustParseAddr("100.64.0.10")
var syntheticPeer = netip.MustParseAddr("100.64.0.11")
var fakeID = identity{"example.test", "s", "sk", "p", "pk", "192.0.2.1:41641"}

func mockGuard(context.Context) (identity, error) { return fakeID, nil }
func fixture() status {
	st := status{BackendState: "Running", TUN: true, Self: &node{ID: "s", PublicKey: "sk", Online: true, TailscaleIPs: []netip.Addr{syntheticSelf}},
		Peer: map[string]*node{"pk": {ID: "p", PublicKey: "pk", Active: true, Online: true, CurAddr: "192.0.2.1:41641", TailscaleIPs: []netip.Addr{syntheticPeer}}}}
	st.CurrentTailnet = &struct{ Name, MagicDNSSuffix string }{"test", "example.test"}
	return st
}
func TestRouteAdmission(t *testing.T) {
	for _, s := range []string{"0.0.0.0", "::", "127.0.0.1", "example.com", "10.1.2.3", "100.128.0.0", "2001:db8::1", "::ffff:100.64.0.1", "fd7a:115c:a1e0::1%eth0"} {
		if _, ok := tailIP(s); ok {
			t.Fatal("accepted outside scope")
		}
	}
	for _, s := range []string{"100.64.0.1", "100.127.255.255", "fd7a:115c:a1e0::1"} {
		if _, ok := tailIP(s); !ok {
			t.Fatal("valid Tailnet address refused")
		}
	}
	baseline := fixture()
	id, e := fromStatus(baseline, syntheticSelf, syntheticPeer)
	if e != nil || id != fakeID {
		t.Fatal("direct path not accepted")
	}
	cases := map[string]func(*status){
		"stopped": func(s *status) { s.BackendState = "Stopped" }, "userspace": func(s *status) { s.TUN = false },
		"self absent": func(s *status) { s.Self = nil }, "self changed": func(s *status) { s.Self.TailscaleIPs = nil },
		"tailnet absent": func(s *status) { s.CurrentTailnet = nil }, "no identity": func(s *status) { s.Peer["pk"].ID = "" },
		"ambiguous": func(s *status) { s.Peer["other"] = s.Peer["pk"] }, "peer expired": func(s *status) { s.Peer["pk"].Expired = true },
		"inactive": func(s *status) { s.Peer["pk"].Active = false }, "offline": func(s *status) { s.Peer["pk"].Online = false },
		"relay": func(s *status) { s.Peer["pk"].CurAddr = "" }, "peer relay": func(s *status) { s.Peer["pk"].PeerRelay = "relay" },
		"unparseable path": func(s *status) { s.Peer["pk"].CurAddr = "not a route" },
	}
	for name, change := range cases {
		t.Run(name, func(t *testing.T) {
			s := fixture()
			change(&s)
			if _, e := fromStatus(s, syntheticSelf, syntheticPeer); e == nil {
				t.Fatal("accepted")
			}
		})
	}
	if guardSame(context.Background(), func(context.Context) (identity, error) { v := fakeID; v.peerKey = "rotated"; return v, nil }, id) == nil {
		t.Fatal("identity rotation was accepted")
	}
}
func TestRefusesNoninteractiveAndWildcard(t *testing.T) {
	for _, a := range [][]string{nil, {"--listen-ip", "0.0.0.0", "--peer-ip", "100.64.0.11", "--port", "42420"},
		{"--listen-ip", "100.64.0.10", "--peer-ip", "100.64.0.11", "--port", "42420"}} {
		var b bytes.Buffer
		if run(a, &b, false) == nil || b.Len() != 0 {
			t.Fatal("unexpected start")
		}
	}
}

type delayedReader struct{ io.Reader }

func (r delayedReader) Read(p []byte) (int, error) {
	time.Sleep(time.Millisecond)
	return r.Reader.Read(p)
}
func TestWireBounds(t *testing.T) {
	for _, v := range [][]byte{nil, {0, 0}, {0xff, 0xff}, {0, 1}, {0, 9, 0, 0, 0, 0, 0, 0, 0, 0, 0}, {0, 1, 1, 0, 1, 2, 0, 0}} {
		if _, e := readFrames(bytes.NewReader(v), limits{1, 100}); e == nil {
			t.Fatal("invalid frame accepted")
		}
	}
	v := bytes.NewReader([]byte{0, 1, 1, 0, 0})
	s, e := readFrames(delayedReader{v}, limits{1, 100})
	if e != nil || s.bytes != 1 || s.nanos == 0 {
		t.Fatal("valid receipt failed")
	}
	for _, s := range []receipt{{1, 0}, {3, 1}, {1, ^uint64(0)}, {1, 1}} {
		var b bytes.Buffer
		_ = encodeReceipt(&b, s)
		if _, e := readReceipt(&b, limits{2, 100}, 2); e == nil {
			t.Fatal("invalid acknowledgement")
		}
	}
}

type slowWriter struct{ calls, bytes int }

func (w *slowWriter) Write(p []byte) (int, error) {
	w.calls++
	w.bytes += len(p)
	time.Sleep(10 * time.Millisecond)
	return len(p), nil
}
func TestStopSchedulingAtClockBudget(t *testing.T) {
	w := new(slowWriter)
	n, e := sendFrames(w, limits{maxBytes, 15})
	if e != nil || n == 0 || n > 2*chunk || uint64(maxBytes) == n {
		t.Fatal("clock budget ignored")
	}
}
func start(t *testing.T, l limits) (pairing, *net.TCPListener, context.CancelFunc, <-chan error) {
	t.Helper()
	// The test binary, not a CLI switch, injects a fake status provider and loopback pair.
	ln, e := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if e != nil {
		t.Fatal(e)
	}
	ip := netip.MustParseAddr("127.0.0.1")
	p, e := newPair(ip)
	if e != nil {
		t.Fatal(e)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 18*time.Second)
	ch := make(chan error, 1)
	go func() { ch <- serve(ctx, ln, p, ip, l, mockGuard, fakeID) }()
	t.Cleanup(cancel)
	return p, ln, cancel, ch
}
func dial(t *testing.T, p pairing, target string) *tls.Conn {
	t.Helper()
	c, e := x509.ParseCertificate(p.tls.Certificates[0].Certificate[0])
	if e != nil {
		t.Fatal(e)
	}
	roots := x509.NewCertPool()
	roots.AddCert(c)
	d := net.Dialer{Timeout: 2 * time.Second}
	conn, e := tls.DialWithDialer(&d, "tcp4", target, &tls.Config{RootCAs: roots, MinVersion: tls.VersionTLS12})
	if e != nil {
		t.Fatal(e)
	}
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	return conn
}
func header(t *testing.T, c io.Writer, token [tokenLen]byte, l limits) {
	t.Helper()
	var h [4 + tokenLen + 8]byte
	copy(h[:4], "MSL1")
	copy(h[4:4+tokenLen], token[:])
	binary.BigEndian.PutUint32(h[4+tokenLen:], l.size)
	binary.BigEndian.PutUint32(h[8+tokenLen:], l.ms)
	if e := writeAll(c, h[:]); e != nil {
		t.Fatal(e)
	}
}
func TestOneShotActualTLS(t *testing.T) {
	l := limits{65537, 500}
	p, ln, _, ch := start(t, l)
	dest := ln.Addr().String()
	bad := dial(t, p, dest)
	token := p.token
	token[0] ^= 1
	header(t, bad, token, l)
	var a [1]byte
	if _, e := io.ReadFull(bad, a[:]); e != nil || a[0] != refused {
		t.Fatal("token refusal")
	}
	_ = bad.Close()
	c := dial(t, p, dest)
	defer c.Close()
	header(t, c, p.token, l)
	var yes [9]byte
	if _, e := io.ReadFull(c, yes[:]); e != nil || yes[0] != okByte {
		t.Fatal("no authorization")
	}
	time.Sleep(4 * time.Millisecond) // Make synthetic small samples measurable on coarse host clocks.
	if n, e := sendFrames(c, l); e != nil || n != uint64(l.size) {
		t.Fatal("upload failed")
	}
	r := bufio.NewReader(c)
	s, e := readReceipt(r, l, uint64(l.size))
	if e != nil || s.nanos == 0 {
		t.Fatal("no upload receipt")
	}
	if _, e = c.Write([]byte{'R'}); e != nil {
		t.Fatal(e)
	}
	d, e := readFrames(delayedReader{r}, l)
	if e != nil || d.bytes != uint64(l.size) {
		t.Fatal("download failed")
	}
	_ = encodeReceipt(c, d)
	if b, e := r.ReadByte(); e != nil || b != done {
		t.Fatal("no completion ack")
	}
	if e := <-ch; e != nil {
		t.Fatal(e)
	}
	again, e := net.DialTimeout("tcp4", dest, 200*time.Millisecond)
	if e == nil {
		again.Close()
		t.Fatal("consumed invitation reused")
	}
}
func TestAbortAndExpiry(t *testing.T) {
	l := limits{8192, 200}
	p, ln, _, ch := start(t, l)
	c := dial(t, p, ln.Addr().String())
	header(t, c, p.token, l)
	var b [9]byte
	_, _ = io.ReadFull(c, b[:])
	_ = c.Close()
	if e := <-ch; !errors.Is(e, errEnd) {
		t.Fatal("disconnect reported success")
	}
	_, _, stop, end := start(t, l)
	stop()
	if e := <-end; !errors.Is(e, errEnd) {
		t.Fatal("cancel did not close listener")
	}
}
func TestEightFailedPairingsClose(t *testing.T) {
	l := limits{1024, 100}
	p, ln, _, ch := start(t, l)
	token := p.token
	token[0] ^= 1
	for i := 0; i < 8; i++ {
		c := dial(t, p, ln.Addr().String())
		header(t, c, token, l)
		var b [1]byte
		_, _ = io.ReadFull(c, b[:])
		_ = c.Close()
	}
	if <-ch == nil {
		t.Fatal("too many attempts accepted")
	}
}

// Run via link-test/integration/run.ps1. No real node addresses or pairing credentials appear in logs.
func TestKotlinInterop(t *testing.T) {
	cp := os.Getenv("MESH_LINK_JAVA_CP")
	java := os.Getenv("MESH_LINK_JAVA")
	if cp == "" || !filepath.IsAbs(java) {
		t.Skip("run integration/run.ps1 for the Kotlin JVM client")
	}
	for _, mode := range []string{"ok", "bad-token", "bad-pin", "cancel", "path-change"} {
		t.Run(mode, func(t *testing.T) {
			l := limits{262149, 700}
			p, ln, stop, ch := start(t, l)
			ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
			defer cancel()
			cmd := exec.CommandContext(ctx, java, "-cp", cp, "com.tailscale.ipn.ui.dashboard.linktest.InteropKt", mode)
			cmd.Stdin = strings.NewReader(p.code(ln.Addr().(*net.TCPAddr).Port) + "\n")
			b, e := cmd.CombinedOutput()
			if e != nil || !strings.Contains(string(b), "PASS "+mode) {
				t.Fatal("Kotlin client did not verify " + mode + " (" + strings.TrimSpace(string(b)) + ")")
			}
			stop()
			e = <-ch
			if (e == nil) != (mode == "ok") {
				t.Fatal("unexpected session result")
			}
		})
	}
}
