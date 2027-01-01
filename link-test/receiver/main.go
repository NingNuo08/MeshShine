// SPDX-License-Identifier: BSD-3-Clause
// mesh-link-receiver is opt-in. It neither changes the network nor installs a service.
package main

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"flag"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
)

type pairing struct {
	family int
	tls    *tls.Config
	token  [tokenLen]byte
	pin    [32]byte
}

func newPair(ip netip.Addr) (pairing, error) {
	var p pairing
	if _, e := rand.Read(p.token[:]); e != nil {
		return p, e
	}
	key, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		return p, e
	}
	sn, e := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 120))
	if e != nil {
		return p, e
	}
	now := time.Now()
	cert := x509.Certificate{Subject: pkix.Name{CommonName: "MeshShine temporary receiver"}, SerialNumber: sn, NotBefore: now.Add(-time.Minute), NotAfter: now.Add(4 * time.Minute),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}, IPAddresses: []net.IP{net.IP(ip.AsSlice())}}
	der, e := x509.CreateCertificate(rand.Reader, &cert, &cert, key.Public(), key)
	if e != nil {
		return p, e
	}
	p.family = 4
	if ip.Is6() {
		p.family = 6
	}
	p.pin = sha256.Sum256(der)
	p.tls = &tls.Config{MinVersion: tls.VersionTLS12, SessionTicketsDisabled: true, Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}}}
	return p, nil
}

// Code is a one-time credential. CLI emits it only to the user's interactive terminal.
func (p pairing) code(port int) string {
	return "MS1." + strconv.Itoa(p.family) + "." + strconv.Itoa(port) + "." + hex.EncodeToString(p.pin[:]) + "." + base64.RawURLEncoding.EncodeToString(p.token[:])
}

var errEnd = errors.New("receiver stopped without a completed sample")

func serve(ctx context.Context, ln *net.TCPListener, p pairing, peer netip.Addr, l limits, g guard, id identity) error {
	// Accept lifetime and active work are both bounded. Cancel covers a stalled TLS handshake as well.
	defer ln.Close()
	off := context.AfterFunc(ctx, func() { _ = ln.Close() })
	defer off()
	for attempts := 0; attempts < 8; attempts++ {
		raw, e := ln.AcceptTCP()
		if e != nil {
			return errEnd
		}
		used, success := func() (bool, bool) {
			defer raw.Close()
			if raw.RemoteAddr().(*net.TCPAddr).AddrPort().Addr().Unmap() != peer {
				return false, false
			}
			off := context.AfterFunc(ctx, func() { _ = raw.Close() })
			defer off()
			if ctx.Err() != nil {
				return false, false
			}
			_ = raw.SetDeadline(time.Now().Add(3 * time.Second))
			c := tls.Server(raw, p.tls)
			if c.HandshakeContext(ctx) != nil {
				return false, false
			}
			used, e := exchange(ctx, c, p.token, l, g, id)
			return used, e == nil
		}()
		if used {
			if success {
				return nil
			}
			return errEnd
		}
	}
	return errEnd
}

// Windows LocalAPI request boundaries can select/reset the active Windows user's profile,
// even when a request is read-only. Do not probe the daemon before refusing that platform.
// Future Windows support needs an independent, reviewed persistent same-user session.
var errPlatform = errors.New("receiver preview supports Linux only; Windows receiver disabled pending safe local-session integration")

func receiverPlatformAllowed(goos string) bool { return goos == "linux" }
func run(args []string, out io.Writer, isTTY bool) error {
	if !receiverPlatformAllowed(runtime.GOOS) {
		return errPlatform
	}
	fs := flag.NewFlagSet("mesh-link-receiver", flag.ContinueOnError)
	// Do not echo unknown or user-provided arguments: addresses and pairing data must not end up in logs.
	fs.SetOutput(io.Discard)
	var selfStr, peerStr string
	var port int
	fs.StringVar(&selfStr, "listen-ip", "", "local Tailnet address")
	fs.StringVar(&peerStr, "peer-ip", "", "one allowed peer Tailnet address")
	fs.IntVar(&port, "port", 0, "port (1024-65535)")
	usage := "Usage: mesh-link-receiver --listen-ip <your-tailnet-ip> --peer-ip <selected-peer-tailnet-ip> --port <1024..65535>. Use a trusted terminal; one session, 120s validity, direct path only."
	if e := fs.Parse(args); e != nil || fs.NArg() != 0 {
		return errors.New(usage)
	}
	self, ok := tailIP(selfStr)
	if !ok {
		return errors.New(usage)
	}
	peer, ok := tailIP(peerStr)
	if !ok || self == peer || peer.BitLen() != self.BitLen() || port < 1024 || port > 65535 {
		return errors.New(usage)
	}
	if !isTTY {
		return errors.New("pairing requires an interactive terminal; redirection is not supported")
	}
	bin, e := exec.LookPath("tailscale")
	if e != nil || !filepath.IsAbs(bin) {
		return errors.New("official tailscale CLI required on PATH")
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	// Anchored to the owner's explicit selection; never use another peer, another account or a relay.
	g := cliGuard(bin, self, peer)
	id, e := g(ctx)
	if e != nil {
		return errRoute
	}
	p, e := newPair(self)
	if e != nil {
		return errEnd
	}
	network := "tcp4"
	if self.Is6() {
		network = "tcp6"
	}
	ln, e := net.ListenTCP(network, net.TCPAddrFromAddrPort(netip.AddrPortFrom(self, uint16(port))))
	if e != nil {
		return errors.New("unavailable local address or port; receiver not started")
	}
	ctx, cancel := context.WithTimeout(ctx, 120*time.Second)
	defer cancel()
	if _, e = fmt.Fprintln(out, "Enter this one-use code on the selected MeshShine peer only. Do not share or log it."); e != nil {
		_ = ln.Close()
		return errEnd
	}
	if _, e = fmt.Fprintln(out, p.code(port)); e != nil {
		_ = ln.Close()
		return errEnd
	}
	return serve(ctx, ln, p, peer, limits{maxBytes, maxMs}, g, id)
}
func main() {
	if len(os.Args) == 2 && strings.EqualFold(os.Args[1], "--version") {
		fmt.Println("mesh-link-receiver MSL1")
		return
	}
	st, e := os.Stdout.Stat()
	tty := e == nil && st.Mode()&os.ModeCharDevice != 0
	if e = run(os.Args[1:], os.Stdout, tty); e != nil {
		fmt.Fprintln(os.Stderr, e.Error())
		os.Exit(1)
	}
	fmt.Println("One bounded measurement completed; receiver closed.")
}
