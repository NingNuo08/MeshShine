// SPDX-License-Identifier: BSD-3-Clause
// Package pinprovider collects and pins positive Windows identity evidence.
// It never opens a LocalAPI session or sends a request. The caller is responsible
// for closing the original watch after EOF, consent withdrawal or any denial.
package pinprovider

import (
	"net"
	"sync"

	"meshshine.local/windows-session/pinplan"
)

type pipeEvidence struct {
	path  string
	pid   uint32
	alive bool
}

type source interface {
	image() (pinplan.Image, error)
	service() (uint32, error)
	process(uint32, pinplan.Image) (pinplan.Process, error)
	pipe(net.Conn) (pipeEvidence, error)
	close()
}

// Provider is a single explicitly-authorized session. Never reuse after
// Close, a failed bind, lost watch, a changed generation or other denial.
// No public interface permits caller-provided trust roots or process evidence.
type Provider struct {
	mu                  sync.Mutex
	source              source
	expected            pinplan.Image
	parent              pinplan.Process
	pin                 *pinplan.Pin
	watch               net.Conn
	closed              bool
	initialDialApproved bool
}

func begin(s source) (*Provider, error) {
	p := &Provider{source: s}
	e, err := s.image()
	p.expected = e
	if err != nil || !validImage(e) || !p.parentValid(true) {
		p.stop()
		return nil, pinplan.ErrDenied
	}
	return p, nil
}

func validImage(e pinplan.Image) bool {
	return e.ExactPath != "" && e.FileID != "" && validHash(e.Digest) &&
		e.TrustedPublisher && e.ProtectedACL && e.NoReparse
}

func validHash(s string) bool {
	if len(s) != 64 {
		return false
	}
	nonzero := false
	for _, r := range s {
		if !(r >= '0' && r <= '9' || r >= 'a' && r <= 'f') {
			return false
		}
		nonzero = nonzero || r != '0'
	}
	return nonzero
}

func validParent(p pinplan.Process, pid uint32, e pinplan.Image) bool {
	return pid != 0 && p.PID == pid && p.Image == e && p.Created != 0 &&
		p.LocalSystem && p.SessionZero && p.IdentityComplete
}

func (p *Provider) stop() {
	if p.closed {
		return
	}
	p.closed = true
	if p.pin != nil {
		p.pin.Close()
	}
	if p.source != nil {
		p.source.close()
	}
}

func (p *Provider) Close() {
	if p == nil {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.stop()
}

func (p *Provider) parentValid(initial bool) bool {
	image, err := p.source.image()
	if err != nil || image != p.expected {
		return false
	}
	id, err := p.source.service()
	if err != nil || id == 0 {
		return false
	}
	before, err := p.source.process(id, image)
	if err != nil || !validParent(before, id, image) {
		return false
	}
	after, err := p.source.process(id, image)
	if err != nil || before != after {
		return false
	}
	id2, err := p.source.service()
	if err != nil || id != id2 {
		return false
	}
	if initial {
		p.parent = before
	}
	return p.parent == before
}

func (p *Provider) collect(c net.Conn) (pinplan.Evidence, bool) {
	image, err := p.source.image()
	if err != nil || image != p.expected {
		return pinplan.Evidence{}, false
	}
	sid, err := p.source.service()
	if err != nil || sid == 0 {
		return pinplan.Evidence{}, false
	}
	a, err := p.source.pipe(c)
	if err != nil || !a.alive || a.path != pinplan.ProtectedPipe || a.pid == 0 {
		return pinplan.Evidence{}, false
	}
	parent, err := p.source.process(sid, image)
	if err != nil || parent != p.parent {
		return pinplan.Evidence{}, false
	}
	child, err := p.source.process(a.pid, image)
	if err != nil {
		return pinplan.Evidence{}, false
	}
	parent2, err := p.source.process(sid, image)
	if err != nil {
		return pinplan.Evidence{}, false
	}
	child2, err := p.source.process(a.pid, image)
	if err != nil {
		return pinplan.Evidence{}, false
	}
	sid2, err := p.source.service()
	if err != nil {
		return pinplan.Evidence{}, false
	}
	b, err := p.source.pipe(c)
	if err != nil || b != a {
		return pinplan.Evidence{}, false
	}
	return pinplan.Evidence{ServiceRunning: true, ExactServiceConfiguration: true,
		ServicePID: sid, ServiceRecheckPID: sid2, PipePath: a.path, PipeServerPID: a.pid,
		PipeRecheckPID: b.pid, PipeAlive: true, Parent: parent, Child: child,
		ParentRecheck: parent2, ChildRecheck: child2}, true
}

func (p *Provider) check(c net.Conn) bool {
	e, ok := p.collect(c)
	return ok && p.pin.Check(e, true)
}

// BeforeDial checks the fixed SCM parent before the one initial authorized
// watch connection. Afterwards it checks the original pinned watch; it does
// not start a service, send bytes, grant consent or permit an extra session.
func (p *Provider) BeforeDial() bool {
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || p.source == nil {
		p.stop()
		return false
	}
	ok := false
	if p.pin == nil {
		ok = !p.initialDialApproved && p.parentValid(false)
		p.initialDialApproved = ok
	} else {
		ok = p.check(p.watch)
	}
	if !ok {
		p.stop()
	}
	return ok
}

// BindWatch is called exactly once on the actual open protected pipe, before
// sending HTTP bytes. The caller retains ownership and prevents concurrent
// connection close while inspecting the pipe handle. EOF must cause Close.
func (p *Provider) BindWatch(c net.Conn) error {
	if p == nil {
		return pinplan.ErrDenied
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || p.source == nil || !p.initialDialApproved || p.pin != nil || c == nil {
		p.stop()
		return pinplan.ErrDenied
	}
	e, ok := p.collect(c)
	if !ok {
		p.stop()
		return pinplan.ErrDenied
	}
	pin, err := pinplan.Bind(e, p.expected)
	if err != nil {
		p.stop()
		return pinplan.ErrDenied
	}
	p.pin = pin
	p.watch = c
	if !p.check(c) {
		p.stop()
		return pinplan.ErrDenied
	}
	return nil
}

// Authorize verifies the original watch and the exact candidate pipe before
// write. A transport must keep the inspected connection alive until the write
// and never retry an operation through another unverified connection.
func (p *Provider) Authorize(c net.Conn) bool {
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return false
	}
	if p.pin == nil || c == nil || !p.check(p.watch) || !p.check(c) || !p.check(p.watch) {
		p.stop()
		return false
	}
	return true
}
