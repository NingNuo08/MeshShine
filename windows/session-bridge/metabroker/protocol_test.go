// SPDX-License-Identifier: BSD-3-Clause
package metabroker

import (
	"encoding/json"
	"meshshine.local/windows-session/pinplan"
	"net"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

type fixture struct {
	active   bool
	closed   bool
	image    pinplan.Image
	evidence pinplan.Evidence
	handles  []uint64
	deny     uint64
	after    func()
}

func makeFixture() *fixture {
	im := pinplan.Image{ExactPath: "fixture", FileID: "id", Digest: strings.Repeat("1", 64), TrustedPublisher: true, ProtectedACL: true, NoReparse: true}
	p := pinplan.Process{PID: 100, ParentPID: 1, Created: 1, LocalSystem: true, SessionZero: true, IdentityComplete: true, Image: im}
	c := pinplan.Process{PID: 101, ParentPID: 100, Created: 2, LocalSystem: true, SessionZero: true, IdentityComplete: true, Image: im}
	e := pinplan.Evidence{ServiceRunning: true, ExactServiceConfiguration: true, ServicePID: 100, ServiceRecheckPID: 100, PipePath: pinplan.ProtectedPipe, PipeServerPID: 101, PipeRecheckPID: 101, PipeAlive: true, Parent: p, Child: c, ParentRecheck: p, ChildRecheck: c}
	return &fixture{active: true, image: im, evidence: e}
}
func (f *fixture) ClientFresh() bool                 { return f.active && !f.closed }
func (f *fixture) Bootstrap() (pinplan.Image, error) { return f.image, nil }
func (f *fixture) Evidence(h uint64) (pinplan.Evidence, error) {
	f.handles = append(f.handles, h)
	if f.after != nil {
		f.after()
	}
	if h == f.deny {
		return pinplan.Evidence{}, ErrDenied
	}
	return f.evidence, nil
}
func (f *fixture) Close()              { f.closed = true }
func send(s *Session, c Command) Reply { b, _ := json.Marshal(c); return s.Handle(b) }
func bindFixture(t *testing.T) (*Session, *fixture) {
	t.Helper()
	f := makeFixture()
	s := NewSession(f, time.Now())
	if !send(s, Command{ID: 1, Op: "begin"}).OK || !send(s, Command{ID: 2, Op: "bind", Watch: 11}).OK {
		t.Fatal("expected bind")
	}
	return s, f
}
func TestBoundSessionExactOrderAndNoData(t *testing.T) {
	s, f := bindFixture(t)
	if !send(s, Command{ID: 3, Op: "check-watch", Watch: 11}).OK {
		t.Fatal("watch check")
	}
	r := send(s, Command{ID: 4, Op: "authorize", Watch: 11, Candidate: 12})
	raw, _ := json.Marshal(r)
	if string(raw) != `{"id":4,"ok":true}` {
		t.Fatal(raw)
	}
	if want := []uint64{11, 11, 11, 12, 11}; len(want) != len(f.handles) {
		t.Fatal(f.handles)
	} else {
		for i, w := range want {
			if f.handles[i] != w {
				t.Fatal(f.handles)
			}
		}
	}
	if !send(s, Command{ID: 5, Op: "close"}).OK || !f.closed {
		t.Fatal("close")
	}
	if send(s, Command{ID: 6, Op: "check-watch", Watch: 11}).OK {
		t.Fatal("closed replay")
	}
}
func TestRejectMalformedIPCAndStickyClose(t *testing.T) {
	for _, raw := range []string{
		`{"id":1,"op":"begin","pid":1}`, `{"id":1,"op":"begin","path":"C:/anything"}`,
		`{"id":1,"op":"begin","watch":42}`, `{"id":1,"op":"begin","candidate":42}`,
		`{"id":1,"id":1,"op":"begin"}`, `{"id":1,"op":"begin"} {}`,
		`{"id":1,"op":"bind","watch":0}`, `{"id":1,"op":"bind","watch":18446744073709551615}`,
		`{"id":1,"op":"read-state"}`, `{"id":1,"op":"start-service"}`,
		`{"id":1,"op":"localapi"}`, `{"id":1,"op":"open-process","watch":1}`,
		` {"id":1,"op":"begin"}`, `{"id":2,"op":"begin"}`, strings.Repeat("a", MaxMessage+1),
	} {
		t.Run(raw[:min(len(raw), 40)], func(t *testing.T) {
			f := makeFixture()
			s := NewSession(f, time.Now())
			if s.Handle([]byte(raw)).OK || !f.closed || len(f.handles) != 0 {
				t.Fatal("unsafe input accepted")
			}
			if send(s, Command{ID: 1, Op: "begin"}).OK {
				t.Fatal("retry")
			}
		})
	}
}
func TestDeniedEvidenceAndExpiryNeverReenable(t *testing.T) {
	for _, change := range []struct {
		name string
		fn   func(*Session, *fixture)
	}{
		{"client gone", func(s *Session, f *fixture) { f.active = false }},
		{"expired", func(s *Session, f *fixture) { s.now = func() time.Time { return s.deadline } }},
		{"watch unavailable", func(s *Session, f *fixture) { f.deny = 11 }},
		{"candidate unavailable", func(s *Session, f *fixture) { f.deny = 12 }},
		{"child reused", func(s *Session, f *fixture) { f.evidence.Child.Created++; f.evidence.ChildRecheck = f.evidence.Child }},
		{"parent changed", func(s *Session, f *fixture) {
			f.evidence.Parent.Created++
			f.evidence.ParentRecheck = f.evidence.Parent
		}},
		{"client lost during metadata proof", func(s *Session, f *fixture) { f.after = func() { f.active = false } }},
		{"policy/owner proof missing", func(s *Session, f *fixture) { f.evidence.ExactServiceConfiguration = false }},
	} {
		t.Run(change.name, func(t *testing.T) {
			s, f := bindFixture(t)
			change.fn(s, f)
			if send(s, Command{ID: 3, Op: "authorize", Watch: 11, Candidate: 12}).OK || !f.closed {
				t.Fatal("expected sticky denial")
			}
			if send(s, Command{ID: 4, Op: "authorize", Watch: 11, Candidate: 12}).OK {
				t.Fatal("retry")
			}
		})
	}
	s, f := bindFixture(t)
	if send(s, Command{ID: 3, Op: "authorize", Watch: 19, Candidate: 12}).OK || !f.closed {
		t.Fatal("watch identity switched")
	}
}

type loopPort struct {
	s      *Session
	closed atomic.Bool
}

func (p *loopPort) Exchange(b []byte) ([]byte, error) {
	if p.closed.Load() {
		return nil, ErrDenied
	}
	return json.Marshal(p.s.Handle(b))
}
func (p *loopPort) Close() error { p.closed.Store(true); p.s.Close(); return nil }

type fdConn struct {
	net.Conn
	h uintptr
}

func (c fdConn) Fd() uintptr { return c.h }
func TestRemotePinOneSessionOnly(t *testing.T) {
	f := makeFixture()
	p := &loopPort{s: NewSession(f, time.Now())}
	r := NewRemotePin(p)
	w := fdConn{nil, 11}
	a := fdConn{nil, 12}
	if !r.BeforeDial() || r.BindWatch(w) != nil || !r.BeforeDial() || !r.Authorize(a) {
		t.Fatal("valid sequence")
	}
	f.deny = 12
	if r.Authorize(a) || !p.closed.Load() || r.BeforeDial() {
		t.Fatal("deny not sticky")
	}
}

type blockingPort struct {
	entered, done chan struct{}
	closed        atomic.Bool
}

func (p *blockingPort) Exchange([]byte) ([]byte, error) {
	close(p.entered)
	<-p.done
	return []byte(`{"id":1,"ok":true}`), nil
}
func (p *blockingPort) Close() error {
	if p.closed.CompareAndSwap(false, true) {
		close(p.done)
	}
	return nil
}
func TestCancelWhileRemoteProofBlocked(t *testing.T) {
	p := &blockingPort{entered: make(chan struct{}), done: make(chan struct{})}
	r := NewRemotePin(p)
	result := make(chan bool, 1)
	go func() { result <- r.BeforeDial() }()
	<-p.entered
	r.Close()
	select {
	case ok := <-result:
		if ok {
			t.Fatal("accepted proof after known close")
		}
	case <-time.After(time.Second):
		t.Fatal("close did not interrupt")
	}
}
