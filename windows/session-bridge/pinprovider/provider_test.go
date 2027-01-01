// SPDX-License-Identifier: BSD-3-Clause
package pinprovider

import (
	"errors"
	"net"
	"strings"
	"testing"

	"meshshine.local/windows-session/pinplan"
)

type fake struct {
	expected pinplan.Image
	procs    map[uint32]pinplan.Process
	pipes    map[net.Conn]pipeEvidence
	pid      uint32
	fail     string
	changes  map[string]func()
	calls    map[string]int
	closed   int
}

func (s *fake) tick(k string) error {
	s.calls[k]++
	if f := s.changes[k]; f != nil {
		f()
	}
	if s.fail == k {
		return errors.New("simulated access denied")
	}
	return nil
}
func (s *fake) image() (pinplan.Image, error) { err := s.tick("image"); return s.expected, err }
func (s *fake) service() (uint32, error)      { err := s.tick("service"); return s.pid, err }
func (s *fake) process(pid uint32, _ pinplan.Image) (pinplan.Process, error) {
	err := s.tick("process")
	return s.procs[pid], err
}
func (s *fake) pipe(c net.Conn) (pipeEvidence, error) { err := s.tick("pipe"); return s.pipes[c], err }
func (s *fake) close()                                { s.closed++ }

func sample(t *testing.T) (*fake, net.Conn, net.Conn) {
	t.Helper()
	w, r := net.Pipe()
	c, z := net.Pipe()
	t.Cleanup(func() { w.Close(); r.Close(); c.Close(); z.Close() })
	image := pinplan.Image{
		ExactPath: `C:\Program Files\Tailscale\tailscaled.exe`, FileID: "synthetic-file-ID", Digest: strings.Repeat("a", 64),
		TrustedPublisher: true, ProtectedACL: true, NoReparse: true,
	}
	parent := pinplan.Process{PID: 100, ParentPID: 1, Created: 5000, LocalSystem: true, SessionZero: true, IdentityComplete: true, Image: image}
	child := parent
	child.PID = 200
	child.ParentPID = 100
	child.Created = 5001
	p := pipeEvidence{path: pinplan.ProtectedPipe, pid: child.PID, alive: true}
	return &fake{expected: image, procs: map[uint32]pinplan.Process{100: parent, 200: child}, pipes: map[net.Conn]pipeEvidence{w: p, c: p},
		pid: 100, changes: map[string]func(){}, calls: map[string]int{}}, w, c
}

func bound(t *testing.T) (*Provider, *fake, net.Conn, net.Conn) {
	t.Helper()
	s, w, c := sample(t)
	p, err := begin(s)
	if err != nil || !p.BeforeDial() || p.BindWatch(w) != nil || !p.Authorize(w) || !p.Authorize(c) || !p.BeforeDial() {
		t.Fatalf("valid synthetic positive evidence denied: %v", err)
	}
	t.Cleanup(p.Close)
	return p, s, w, c
}
func TestProviderAcceptsDistinctDirectChildAndOriginalWatch(t *testing.T) { bound(t) }

func TestInitialFailClosed(t *testing.T) {
	tests := map[string]func(*fake){
		"nonhex expected digest":     func(s *fake) { s.expected.Digest = strings.Repeat("q", 64) },
		"zero expected digest":       func(s *fake) { s.expected.Digest = strings.Repeat("0", 64) },
		"uppercase digest":           func(s *fake) { s.expected.Digest = strings.Repeat("A", 64) },
		"missing signature":          func(s *fake) { s.expected.TrustedPublisher = false },
		"unprotected image":          func(s *fake) { s.expected.ProtectedACL = false },
		"reparse":                    func(s *fake) { s.expected.NoReparse = false },
		"no file id":                 func(s *fake) { s.expected.FileID = "" },
		"image access denied":        func(s *fake) { s.fail = "image" },
		"SCM access denied":          func(s *fake) { s.fail = "service" },
		"process access denied":      func(s *fake) { s.fail = "process" },
		"no running service":         func(s *fake) { s.pid = 0 },
		"incorrect parent":           func(s *fake) { p := s.procs[100]; p.PID = 5; s.procs[100] = p },
		"parent incorrect signer":    func(s *fake) { p := s.procs[100]; p.Image.TrustedPublisher = false; s.procs[100] = p },
		"parent no token":            func(s *fake) { p := s.procs[100]; p.LocalSystem = false; s.procs[100] = p },
		"parent nonzero session":     func(s *fake) { p := s.procs[100]; p.SessionZero = false; s.procs[100] = p },
		"parent metadata incomplete": func(s *fake) { p := s.procs[100]; p.IdentityComplete = false; s.procs[100] = p },
		"parent created unknown":     func(s *fake) { p := s.procs[100]; p.Created = 0; s.procs[100] = p },
		"SCM changes during initial check": func(s *fake) {
			s.changes["service"] = func() {
				if s.calls["service"] == 2 {
					s.pid = 101
				}
			}
		},
	}
	for name, mutate := range tests {
		t.Run(name, func(t *testing.T) {
			s, _, _ := sample(t)
			mutate(s)
			p, err := begin(s)
			if p != nil || !errors.Is(err, pinplan.ErrDenied) || s.closed != 1 || s.calls["pipe"] != 0 {
				t.Fatal("must deny before any pipe access")
			}
		})
	}
}
func TestBeforeInitialDialMustRecheck(t *testing.T) {
	s, _, _ := sample(t)
	p, err := begin(s)
	if err != nil {
		t.Fatal(err)
	}
	parent := s.procs[100]
	parent.Created++
	s.procs[100] = parent
	if p.BeforeDial() || p.BeforeDial() || s.closed != 1 {
		t.Fatal("generation changed; permanent denial required")
	}
}
func TestBindFailureAndNoRepin(t *testing.T) {
	tests := map[string]func(*fake, net.Conn){
		"same PID as SCM":             func(s *fake, w net.Conn) { x := s.pipes[w]; x.pid = 100; s.pipes[w] = x },
		"dev pipe":                    func(s *fake, w net.Conn) { x := s.pipes[w]; x.path = `\\.\pipe\Tailscale\tailscaled`; s.pipes[w] = x },
		"pipe ended":                  func(s *fake, w net.Conn) { x := s.pipes[w]; x.alive = false; s.pipes[w] = x },
		"pipe access denied":          func(s *fake, _ net.Conn) { s.fail = "pipe" },
		"wrong parent":                func(s *fake, _ net.Conn) { x := s.procs[200]; x.ParentPID = 99; s.procs[200] = x },
		"child token denied":          func(s *fake, _ net.Conn) { x := s.procs[200]; x.IdentityComplete = false; s.procs[200] = x },
		"child created before parent": func(s *fake, _ net.Conn) { x := s.procs[200]; x.Created = 4999; s.procs[200] = x },
		"child different path": func(s *fake, _ net.Conn) {
			x := s.procs[200]
			x.Image.ExactPath = `C:\other\tailscaled.exe`
			s.procs[200] = x
		},
		"child wrong file id": func(s *fake, _ net.Conn) { x := s.procs[200]; x.Image.FileID = "different"; s.procs[200] = x },
		"child wrong digest": func(s *fake, _ net.Conn) {
			x := s.procs[200]
			x.Image.Digest = strings.Repeat("b", 64)
			s.procs[200] = x
		},
		"child signer wrong":    func(s *fake, _ net.Conn) { x := s.procs[200]; x.Image.TrustedPublisher = false; s.procs[200] = x },
		"child nonzero session": func(s *fake, _ net.Conn) { x := s.procs[200]; x.SessionZero = false; s.procs[200] = x },
		"child wrong user":      func(s *fake, _ net.Conn) { x := s.procs[200]; x.LocalSystem = false; s.procs[200] = x },
		"pipe changes during check": func(s *fake, w net.Conn) {
			s.changes["pipe"] = func() {
				if s.calls["pipe"] == 2 {
					x := s.pipes[w]
					x.pid = 201
					s.pipes[w] = x
				}
			}
		},
		"SCM changes during check": func(s *fake, _ net.Conn) {
			first := s.calls["service"]
			s.changes["service"] = func() {
				if s.calls["service"] == first+2 {
					s.pid = 101
				}
			}
		},
	}
	for name, mutate := range tests {
		t.Run(name, func(t *testing.T) {
			s, w, c := sample(t)
			p, err := begin(s)
			if err != nil || !p.BeforeDial() {
				t.Fatal("pre-dial proof failed", err)
			}
			mutate(s, w)
			if p.BindWatch(w) == nil || p.BindWatch(c) == nil || p.BeforeDial() || p.Authorize(c) || s.closed != 1 {
				t.Fatal("must permanently deny failed session")
			}
		})
	}
}
func TestPinnedSessionDeniesChange(t *testing.T) {
	tests := map[string]func(*fake, net.Conn, net.Conn){
		"parent PID reused": func(s *fake, _, _ net.Conn) { x := s.procs[100]; x.Created++; s.procs[100] = x },
		"child PID reused":  func(s *fake, _, _ net.Conn) { x := s.procs[200]; x.Created++; s.procs[200] = x },
		"new child after restart": func(s *fake, w, c net.Conn) {
			x := s.procs[200]
			x.PID++
			x.Created++
			s.procs[x.PID] = x
			f := s.pipes[w]
			f.pid = x.PID
			s.pipes[w] = f
			s.pipes[c] = f
		},
		"watch ended":               func(s *fake, w, _ net.Conn) { x := s.pipes[w]; x.alive = false; s.pipes[w] = x },
		"unknown watch":             func(s *fake, w, _ net.Conn) { delete(s.pipes, w) },
		"candidate wrong server":    func(s *fake, _, c net.Conn) { x := s.pipes[c]; x.pid = 100; s.pipes[c] = x },
		"candidate wrong path":      func(s *fake, _, c net.Conn) { x := s.pipes[c]; x.path = "not verified"; s.pipes[c] = x },
		"candidate ended":           func(s *fake, _, c net.Conn) { x := s.pipes[c]; x.alive = false; s.pipes[c] = x },
		"SCM disappeared":           func(s *fake, _, _ net.Conn) { s.pid = 0 },
		"expected ACL changed":      func(s *fake, _, _ net.Conn) { s.expected.ProtectedACL = false },
		"expected digest changed":   func(s *fake, _, _ net.Conn) { s.expected.Digest = strings.Repeat("b", 64) },
		"expected signer changed":   func(s *fake, _, _ net.Conn) { s.expected.TrustedPublisher = false },
		"token metadata now denied": func(s *fake, _, _ net.Conn) { s.fail = "process" },
		"watch loss after candidate verified": func(s *fake, w, _ net.Conn) {
			count := s.calls["pipe"]
			s.changes["pipe"] = func() {
				if s.calls["pipe"] == count+5 {
					x := s.pipes[w]
					x.alive = false
					s.pipes[w] = x
				}
			}
		},
	}
	for name, mutate := range tests {
		t.Run(name, func(t *testing.T) {
			p, s, w, c := bound(t)
			mutate(s, w, c)
			if p.Authorize(c) || p.Authorize(w) || p.BeforeDial() || p.BindWatch(w) == nil || s.closed != 1 {
				t.Fatal("changed evidence must invalidate for this session")
			}
		})
	}
}
func TestNoWritesOrDialOnUnboundAndClosed(t *testing.T) {
	s, w, _ := sample(t)
	p, err := begin(s)
	if err != nil {
		t.Fatal(err)
	}
	if p.Authorize(w) || s.calls["pipe"] != 0 || s.closed != 1 {
		t.Fatal("cannot authorize unbound")
	}
	p.Close()
	p.Close()
	if s.closed != 1 {
		t.Fatal("double release")
	}
}
func TestExplicitCloseAndSecondBind(t *testing.T) {
	p, s, w, c := bound(t)
	if p.BindWatch(c) == nil || p.Authorize(w) || s.closed != 1 {
		t.Fatal("new bind must be denied")
	}
	p.Close()
	if s.closed != 1 {
		t.Fatal("double release")
	}
}
func TestNoUnsignedStandalone(t *testing.T) {
	if p, err := NewStandalone(); p != nil || !errors.Is(err, pinplan.ErrDenied) {
		t.Fatal("absent release anchors must deny")
	}
}
func TestOfficialVersionGate(t *testing.T) {
	for _, s := range []string{"1.104.6", "1.106.7", "1.106.7.0", "1.106.7-abc-g233", "1.104.6.0-release"} {
		if !officialVersion(s) {
			t.Fatalf("reviewed version rejected: %s", s)
		}
	}
	for _, s := range []string{"1.106.6", "1.106.6-1-t30c547a20-g232ccd588", "1.106.8", "1.106.70", "1.106.7.1", "1.104.5", "1.106.7-", "1.106.7\n", " 1.106.7", "1.106.7-" + strings.Repeat("a", 101)} {
		if officialVersion(s) {
			t.Fatalf("unreviewed version accepted: %s", s)
		}
	}
	if s, ok := fixedVersion(0x1006a, 0x70000); !ok || s != "1.106.7" {
		t.Fatal("fixed reviewed version")
	}
	if _, ok := fixedVersion(0x1006a, 0x60000); ok {
		t.Fatal("unreviewed fixed version accepted")
	}
	if versionMatchesNumeric("1.104.6", "1.106.7") {
		t.Fatal("numeric and string disagree")
	}
}
func TestServiceConfigAndPipeExactness(t *testing.T) {
	path := `C:\Program Files\Tailscale\tailscaled.exe`
	if !serviceConfigMatches(path, path, "LocalSystem") || !serviceConfigMatches(path, "\""+path+"\"", `NT AUTHORITY\SYSTEM`) {
		t.Fatal("reviewed identity")
	}
	for _, v := range []string{path + " /subproc", "\"" + path + "\" -socket=other", "tailscaled", path + " ", "\"" + path, "", `C:\Tailscale\tailscaled.exe`} {
		if serviceConfigMatches(path, v, "LocalSystem") {
			t.Fatalf("service path unexpectedly accepted: %s", v)
		}
	}
	if serviceConfigMatches(path, path, `NT AUTHORITY\LocalService`) {
		t.Fatal("wrong user")
	}
	for _, v := range []string{`\ProtectedPrefix\Administrators\Tailscale\tailscaled`, `\Device\NamedPipe\ProtectedPrefix\Administrators\Tailscale\tailscaled`} {
		if !validPipeName(v) {
			t.Fatal("known pipe path")
		}
	}
	for _, v := range []string{`\Device\NamedPipe\Tailscale\tailscaled`, `\ProtectedPrefix\Administrators\Tailscale\tailscaled-dev`, `\Attacker\ProtectedPrefix\Administrators\Tailscale\tailscaled`, `\ProtectedPrefix\Administrators\Tailscale\tailscaled\`} {
		if validPipeName(v) {
			t.Fatal("unknown pipe path accepted")
		}
	}
}

func TestInitialDialExactlyOnce(t *testing.T) {
	s, w, _ := sample(t)
	p, err := begin(s)
	if err != nil {
		t.Fatal(err)
	}
	if p.BindWatch(w) == nil || s.calls["pipe"] != 0 || p.BeforeDial() {
		t.Fatal("binding without initial approval must deny")
	}
	s, w, _ = sample(t)
	p, err = begin(s)
	if err != nil || !p.BeforeDial() {
		t.Fatal("initial approval missing", err)
	}
	if p.BeforeDial() || p.BindWatch(w) == nil || s.calls["pipe"] != 0 {
		t.Fatal("cannot grant repeated unbound pre-dial approval")
	}
	var zero Provider
	if zero.BeforeDial() || zero.BindWatch(w) == nil || zero.Authorize(w) {
		t.Fatal("zero value denies")
	}
}

func TestPipeConnectedIsNotBufferAvailability(t *testing.T) {
	var info [10]uint32
	info[1] = 2
	info[8] = 3
	if !validPipeState(info) {
		t.Fatal("connected client should pass")
	}
	info[5] = 1024 // readable bytes left even when server gone
	for _, state := range []uint32{0, 1, 2, 4, 8} {
		info[8] = state
		if validPipeState(info) {
			t.Fatalf("non-connected state %d passed", state)
		}
	}
	info[8] = 3
	info[9] = 1
	if validPipeState(info) {
		t.Fatal("server end must deny")
	}
	info[9] = 0
	info[1] = 1
	if validPipeState(info) {
		t.Fatal("non-full-duplex must deny")
	}
}
