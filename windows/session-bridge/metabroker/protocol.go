// SPDX-License-Identifier: BSD-3-Clause
// Package metabroker is the narrowly bounded, read-only metadata protocol
// for a separately approved native Windows helper. It never opens a service
// pipe, elevates its caller, sends LocalAPI, reads state content or exposes a
// process/handle/token. A native authenticated endpoint is independently
// required; the experiment must not expose this protocol to arbitrary peers.
package metabroker

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"meshshine.local/windows-session/pinplan"
)

const (
	MaxMessage  = 256
	MaxCommands = 20000
	MaxLifetime = 30 * time.Minute
)

var ErrDenied = errors.New("metadata session proof unavailable")

type Command struct {
	ID        uint64 `json:"id"`
	Op        string `json:"op"`
	Watch     uint64 `json:"watch,omitempty"`
	Candidate uint64 `json:"candidate,omitempty"`
}
type Reply struct {
	ID uint64 `json:"id"`
	OK bool   `json:"ok"`
}

func canonical(raw []byte, v any) bool {
	if len(raw) == 0 || len(raw) > MaxMessage {
		return false
	}
	d := json.NewDecoder(bytes.NewReader(raw))
	d.DisallowUnknownFields()
	if d.Decode(v) != nil || d.Decode(new(any)) != io.EOF {
		return false
	}
	b, e := json.Marshal(v)
	return e == nil && bytes.Equal(b, raw)
}
func validHandle(h uint64) bool { return h != 0 && h != ^uint64(0) && h < 1<<63 }
func parse(raw []byte) (Command, bool) {
	var c Command
	if !canonical(raw, &c) || c.ID == 0 || c.ID > MaxCommands {
		return c, false
	}
	switch c.Op {
	case "begin", "close":
		return c, c.Watch == 0 && c.Candidate == 0
	case "bind", "check-watch":
		return c, validHandle(c.Watch) && c.Candidate == 0
	case "authorize":
		return c, validHandle(c.Watch) && validHandle(c.Candidate)
	default:
		return c, false
	}
}

// NativeObserver must authenticate the transport peer from kernel metadata,
// bind its non-elevated user/logon session, verified signed bridge image and
// process generation, and separately prove fixed own install/private state.
// Evidence duplicates ONLY the authenticated peer's supplied local handle,
// accepts only the actual fixed protected Tailscale CLIENT pipe, validates its
// real parent/child metadata without reading/writing payload and immediately
// closes the duplicate. Never retain or return handles, tokens, file content,
// path input, raw metadata, arbitrary PID. A false result is permanent.
type NativeObserver interface {
	ClientFresh() bool
	Bootstrap() (pinplan.Image, error)
	Evidence(handle uint64) (pinplan.Evidence, error)
	Close()
}

type Session struct {
	observer    NativeObserver
	mu          sync.Mutex
	last, watch uint64
	image       pinplan.Image
	pin         *pinplan.Pin
	deadline    time.Time
	closed      bool
	now         func() time.Time
}

// A server may create a Session only after successful native endpoint+client
// authentication and explicit short-lived consent; tests use an in-memory
// observer, not a substitute for real identity verification.
func NewSession(observer NativeObserver, now time.Time) *Session {
	return &Session{observer: observer, deadline: now.Add(MaxLifetime), now: time.Now}
}
func (s *Session) haltLocked() {
	if s.closed {
		return
	}
	s.closed = true
	if s.pin != nil {
		s.pin.Close()
	}
	if s.observer != nil {
		s.observer.Close()
	}
}
func (s *Session) Close() { s.mu.Lock(); defer s.mu.Unlock(); s.haltLocked() }
func (s *Session) fresh() bool {
	return !s.closed && s.observer != nil && s.now().Before(s.deadline) && s.observer.ClientFresh()
}
func (s *Session) check(h uint64) bool {
	if !s.fresh() || s.pin == nil {
		return false
	}
	e, err := s.observer.Evidence(h)
	return err == nil && s.fresh() && s.pin.Check(e, true)
}

// Handle accepts one canonical frame without newline. Even a malformed or
// out-of-sequence request permanently ends this session. Reply contains no
// evidence details, SID, token, PID, paths, hashes or state/URL.
func (s *Session) Handle(raw []byte) Reply {
	s.mu.Lock()
	defer s.mu.Unlock()
	c, valid := parse(raw)
	deny := Reply{ID: c.ID}
	if !valid || !s.fresh() || c.ID != s.last+1 {
		s.haltLocked()
		return deny
	}
	s.last = c.ID
	ok := false
	switch c.Op {
	case "begin":
		if c.ID == 1 && s.watch == 0 {
			var err error
			s.image, err = s.observer.Bootstrap()
			ok = err == nil && s.fresh()
		}
	case "bind":
		if c.ID > 1 && s.watch == 0 && s.pin == nil {
			e, err := s.observer.Evidence(c.Watch)
			if err == nil && s.fresh() {
				s.pin, err = pinplan.Bind(e, s.image)
				if err == nil {
					s.watch = c.Watch
					ok = true
				}
			}
		}
	case "check-watch":
		ok = s.watch != 0 && c.Watch == s.watch && s.check(c.Watch)
	case "authorize":
		ok = s.watch != 0 && c.Watch == s.watch && s.check(c.Watch) && s.check(c.Candidate) && s.check(c.Watch)
	case "close":
		ok = true
		s.haltLocked()
	}
	if c.Op != "close" && (!ok || !s.fresh()) {
		ok = false
		s.haltLocked()
	}
	return Reply{c.ID, ok}
}

// Port must be an already authenticated local IPC channel bound to the
// separately consented elevated helper process. Exchange is bounded and
// serial; Close must interrupt a blocked exchange. A nonce/name alone, a
// caller-supplied process ID, or an unsigned helper is not authentication.
type Port interface {
	Exchange([]byte) ([]byte, error)
	Close() error
}
type RemotePin struct {
	mu           sync.Mutex
	port         Port
	next, watch  uint64
	bound, began bool
	stop         atomic.Bool
	closeOnce    sync.Once
}

// NewRemotePin accepts no socket name or launcher. Until a reviewed native
// endpoint authenticates the helper, production must not create this adapter.
func NewRemotePin(port Port) *RemotePin { return &RemotePin{port: port} }
func (p *RemotePin) Close() {
	if p == nil {
		return
	}
	p.stop.Store(true)
	p.closeOnce.Do(func() {
		if p.port != nil {
			_ = p.port.Close()
		}
	})
}
func (p *RemotePin) exchange(op string, w, c uint64) bool {
	if p.stop.Load() || p.port == nil || p.next >= MaxCommands {
		return false
	}
	p.next++
	raw, e := json.Marshal(Command{p.next, op, w, c})
	if e != nil {
		return false
	}
	b, e := p.port.Exchange(raw)
	var r Reply
	return e == nil && !p.stop.Load() && canonical(b, &r) && r.ID == p.next && r.OK
}
func (p *RemotePin) BeforeDial() bool {
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.stop.Load() {
		return false
	}
	var ok bool
	if !p.began {
		ok = p.exchange("begin", 0, 0)
		p.began = ok
	} else if p.bound {
		ok = p.exchange("check-watch", p.watch, 0)
	}
	if !ok {
		p.Close()
	}
	return ok
}
func handle(c net.Conn) (uint64, bool) {
	f, ok := c.(interface{ Fd() uintptr })
	if !ok {
		return 0, false
	}
	h := uint64(f.Fd())
	return h, validHandle(h)
}
func (p *RemotePin) BindWatch(c net.Conn) error {
	if p == nil {
		return ErrDenied
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	h, ok := handle(c)
	if !ok || p.stop.Load() || !p.began || p.bound || !p.exchange("bind", h, 0) {
		p.Close()
		return ErrDenied
	}
	p.watch = h
	p.bound = true
	return nil
}
func (p *RemotePin) Authorize(c net.Conn) bool {
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	h, ok := handle(c)
	ok = ok && !p.stop.Load() && p.bound && p.exchange("authorize", p.watch, h)
	if !ok {
		p.Close()
	}
	return ok
}

// Read/write helpers intentionally contain no unbounded framing or arbitrary
// JSON/metadata fields. The server supplies its authenticated stream with
// deadline; the remote port is never this function alone.
func WriteFrame(w io.Writer, raw []byte) error {
	if len(raw) == 0 || len(raw) > MaxMessage || bytes.ContainsAny(raw, "\r\n") {
		return ErrDenied
	}
	data := append(bytes.Clone(raw), '\n')
	n, e := w.Write(data)
	if e != nil || n != len(data) {
		return fmt.Errorf("%w: short frame", ErrDenied)
	}
	return nil
}

func (s *Session) Closed() bool { s.mu.Lock(); defer s.mu.Unlock(); return s.closed }
