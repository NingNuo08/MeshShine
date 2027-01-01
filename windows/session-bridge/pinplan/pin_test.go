// SPDX-License-Identifier: BSD-3-Clause
package pinplan

import (
	"strings"
	"testing"
)

func h(x string) string { return strings.Repeat(x, 64) }
func evidence() (Image, Evidence) {
	im := Image{ExactPath: `C:\Program Files\MeshShine\Core\tailscaled.exe`, FileID: "fixture-file-id", Digest: h("a"), TrustedPublisher: true, ProtectedACL: true, NoReparse: true}
	p := Process{PID: 12, Created: 100, LocalSystem: true, SessionZero: true, IdentityComplete: true, Image: im}
	c := p
	c.PID = 13
	c.ParentPID = p.PID
	c.Created = 120
	return im, Evidence{ServiceRunning: true, ExactServiceConfiguration: true, ServicePID: 12, ServiceRecheckPID: 12, PipePath: ProtectedPipe, PipeServerPID: 13, PipeRecheckPID: 13, PipeAlive: true, Parent: p, Child: c, ParentRecheck: p, ChildRecheck: c}
}
func TestRealUpstreamChildNotSCMParentShape(t *testing.T) {
	im, e := evidence()
	p, err := Bind(e, im)
	if err != nil || !p.Check(e, true) {
		t.Fatal("verified child denied")
	}
	p.Close()
	if p.Check(e, true) {
		t.Fatal("closed watch resumed")
	}
}
func TestUnverifiedOrInconsistentIdentityDenied(t *testing.T) {
	changes := map[string]func(*Evidence){"stopped-service": func(e *Evidence) { e.ServiceRunning = false }, "service-config": func(e *Evidence) { e.ExactServiceConfiguration = false }, "scm-pid-changed": func(e *Evidence) { e.ServiceRecheckPID = 25 }, "pipe-pid-changed": func(e *Evidence) { e.PipeRecheckPID = 25 }, "dev-pipe": func(e *Evidence) { e.PipePath = `\\.\pipe\tailscale-dev` }, "pipe-eof": func(e *Evidence) { e.PipeAlive = false }, "parent-incomplete": func(e *Evidence) { e.Parent.IdentityComplete = false }, "child-incomplete": func(e *Evidence) { e.Child.IdentityComplete = false }, "other-token": func(e *Evidence) { e.Child.LocalSystem = false }, "other-session": func(e *Evidence) { e.Child.SessionZero = false }, "not-direct-child": func(e *Evidence) { e.Child.ParentPID = 29; e.ChildRecheck = e.Child }, "child-born-before-parent": func(e *Evidence) { e.Child.Created = 99; e.ChildRecheck = e.Child }, "parent-is-pipe": func(e *Evidence) {
		e.Child = e.Parent
		e.ChildRecheck = e.Parent
		e.PipeServerPID = e.Parent.PID
		e.PipeRecheckPID = e.Parent.PID
	}, "child-name-only": func(e *Evidence) { e.Child.Image.ExactPath = `C:\Users\fake\tailscaled.exe`; e.ChildRecheck = e.Child }, "wrong-file-id": func(e *Evidence) { e.Child.Image.FileID = "other"; e.ChildRecheck = e.Child }, "wrong-hash": func(e *Evidence) { e.Child.Image.Digest = h("b"); e.ChildRecheck = e.Child }, "unverified-signature": func(e *Evidence) { e.Child.Image.TrustedPublisher = false; e.ChildRecheck = e.Child }, "user-writable": func(e *Evidence) { e.Child.Image.ProtectedACL = false; e.ChildRecheck = e.Child }, "reparse": func(e *Evidence) { e.Child.Image.NoReparse = false; e.ChildRecheck = e.Child }, "child-reuse": func(e *Evidence) { e.ChildRecheck.Created++ }, "parent-reuse": func(e *Evidence) { e.ParentRecheck.Created++ }}
	for n, f := range changes {
		t.Run(n, func(t *testing.T) {
			im, e := evidence()
			f(&e)
			if _, err := Bind(e, im); err == nil {
				t.Fatal("unsafe pipe accepted")
			}
		})
	}
}
func TestWatchNeverRepinsToNewChildOrPIDReuse(t *testing.T) {
	for _, kind := range []string{"new-child", "same-pid-new-child", "new-parent", "closed-original-watch"} {
		t.Run(kind, func(t *testing.T) {
			im, e := evidence()
			pin, _ := Bind(e, im)
			next := e
			alive := true
			switch kind {
			case "new-child":
				next.Child.PID = 20
				next.Child.Created++
				next.PipeServerPID = 20
				next.PipeRecheckPID = 20
				next.ChildRecheck = next.Child
			case "same-pid-new-child":
				next.Child.Created++
				next.ChildRecheck = next.Child
			case "new-parent":
				next.Parent.Created++
				next.ParentRecheck = next.Parent
			case "closed-original-watch":
				alive = false
			}
			if pin.Check(next, alive) || pin.Check(e, true) {
				t.Fatal("lost generation repinned")
			}
		})
	}
}
