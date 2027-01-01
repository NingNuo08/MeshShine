// SPDX-License-Identifier: BSD-3-Clause
// Package pinplan models the positive identity evidence necessary to bind the
// upstream Windows SCM parent and its actual LocalAPI /subproc child. This is
// not a Windows process inspector and has no privileged or network operations.
package pinplan

import (
	"errors"
	"strings"
)

const ProtectedPipe = `\\.\pipe\ProtectedPrefix\Administrators\Tailscale\tailscaled`

var ErrDenied = errors.New("daemon process identity unavailable or changed")

func hash(s string) bool {
	if len(s) != 64 || s == strings.Repeat("0", 64) {
		return false
	}
	for _, r := range s {
		if !(r >= '0' && r <= '9' || r >= 'a' && r <= 'f') {
			return false
		}
	}
	return true
}

// ExactPath/FileID/Digest describe one verified, ACL-protected executable.
// Process evidence must come from actual Windows handle/creation metadata,
// never process name, command output, caller-supplied path or a guessed parent.
// If ordinary-user metadata access is denied, fail closed (not a dev pipe).
type Image struct {
	ExactPath, FileID, Digest                 string
	TrustedPublisher, ProtectedACL, NoReparse bool
}

func (i Image) valid() bool {
	return i.ExactPath != "" && i.FileID != "" && hash(i.Digest) && i.TrustedPublisher && i.ProtectedACL && i.NoReparse
}

type Process struct {
	PID, ParentPID                             uint32
	Created                                    uint64
	LocalSystem, SessionZero, IdentityComplete bool
	Image                                      Image
}

func (p Process) valid() bool {
	return p.PID > 0 && p.Created > 0 && p.LocalSystem && p.SessionZero && p.IdentityComplete && p.Image.valid()
}

type Evidence struct {
	ServiceRunning, ExactServiceConfiguration bool
	ServicePID, ServiceRecheckPID             uint32
	PipePath                                  string
	PipeServerPID, PipeRecheckPID             uint32
	PipeAlive                                 bool
	Parent, Child                             Process
	ParentRecheck, ChildRecheck               Process
}

func (e Evidence) valid(expected Image) bool {
	return expected.valid() && e.ServiceRunning && e.ExactServiceConfiguration && e.PipePath == ProtectedPipe && e.PipeAlive &&
		e.Parent.valid() && e.Child.valid() && e.ServicePID == e.Parent.PID && e.ServicePID == e.ServiceRecheckPID && e.PipeServerPID == e.Child.PID && e.PipeServerPID == e.PipeRecheckPID && e.Child.PID != e.Parent.PID &&
		e.Child.ParentPID == e.Parent.PID && e.Child.Created > e.Parent.Created && e.Parent.Image == expected && e.Child.Image == expected &&
		e.ParentRecheck == e.Parent && e.ChildRecheck == e.Child
}

// The signed install manifest (own standalone build) or independently verified
// official program-files service establishes expected image. No fallback from
// this reviewed child architecture to a same-name arbitrary process.
type Pin struct {
	parent, child Process
	expected      Image
	closed        bool
}

func Bind(e Evidence, expected Image) (*Pin, error) {
	if !e.valid(expected) {
		return nil, ErrDenied
	}
	return &Pin{e.Parent, e.Child, expected, false}, nil
}

// Any changed process generation, service config, policy-relevant trust,
// protected pipe evidence or the original watch liveness invalidates forever.
// A new child, even of the same parent after automatic crash recovery, requires
// a new explicit user session. Reuse of numeric PIDs is not continuity.
func (p *Pin) Check(e Evidence, originalWatchAlive bool) bool {
	if p == nil || p.closed {
		return false
	}
	if !originalWatchAlive || !e.valid(p.expected) || e.Parent != p.parent || e.Child != p.child {
		p.closed = true
		return false
	}
	return true
}
func (p *Pin) Close() {
	if p != nil {
		p.closed = true
	}
}
