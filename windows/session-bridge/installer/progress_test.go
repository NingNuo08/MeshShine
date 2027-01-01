// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"meshshine.local/windows-session/installplan"
	"testing"
)

// Fake resource host models actual fixed service and file/state transitions,
// not Windows. The same progress gate is used by the real native adapter.
type resourceFixture struct {
	req                                      installplan.Request
	p                                        installplan.PackageEvidence
	m                                        installplan.MachineEvidence
	progress                                 progress
	globalClear, acl, hashes, owner, stopped bool
	stateID, oldStateID                      uint64
	serviceStart                             string
	staged, installed, backup                map[string]bool
	journal                                  bool
	lastIntent                               installplan.Step
	injectStep                               installplan.Step
	inject                                   string
	operations                               []installplan.Step
	retained                                 bool
	started                                  int
	foreignTouched                           int
}

func newFixture(t *testing.T, op installplan.Operation) *resourceFixture {
	m := freshMachine()
	p := verifiedFixture(t).packageEvidence(true, true)
	f := &resourceFixture{req: installplan.Request{Operation: op, ExplicitConfirm: true, AllowInterruption: op != installplan.Install}, p: p, m: m, globalClear: true, acl: true, hashes: true, owner: true, stopped: true, staged: map[string]bool{}, installed: map[string]bool{}, backup: map[string]bool{}, progress: progress{op: op, allowInterruption: op != installplan.Install}}
	if op != installplan.Install {
		f.progress.stateOwned = true
		f.progress.serviceOwned = true
		f.stateID = 123
		f.oldStateID = 123
		f.serviceStart = "demand"
		for _, n := range requiredPaths {
			f.installed[n] = true
		}
		f.progress.oldCount = len(f.installed)
		f.m.Service = installplan.Owned
		f.m.ProductFiles = installplan.Owned
		f.m.SharedState = installplan.Owned
		f.m.Receipt = installplan.Owned
		f.m.SafeProgramFilesACL = true
		f.m.SafeStateACL = true
		f.m.ExactServiceConfig = true
		f.m.ReceiptVerified = true
		f.m.ExistingVersion = installplan.Version{Major: 0, Minor: 4, Patch: 0}
		f.m.ExistingPublisherAnchor = p.OwnPublisherAnchor
		f.m.ExistingDaemonDigest = p.DaemonDigest
		f.m.ReceiptID = hash("e")
		if op == installplan.UninstallKeepState {
			f.p.ProductVersion = f.m.ExistingVersion
		}
	}
	return f
}
func (f *resourceFixture) Acquire() error {
	if !f.globalClear {
		return ErrDenied
	}
	return nil
}
func (f *resourceFixture) Release() {}
func (f *resourceFixture) Preflight(installplan.Request) (installplan.PackageEvidence, installplan.MachineEvidence, error) {
	if !f.acl || !f.hashes || !f.owner || !f.stopped {
		return f.p, f.m, ErrDenied
	}
	return f.p, f.m, nil
}
func (f *resourceFixture) BeginJournal(string, installplan.Plan) error { f.journal = true; return nil }
func (f *resourceFixture) live() bool {
	return f.globalClear && f.acl && f.hashes && f.owner && f.stopped && f.journal && (!f.progress.stateOwned || f.stateID != 0)
}
func (f *resourceFixture) VerifyBefore(s installplan.Step) error {
	if s == f.injectStep {
		switch f.inject {
		case "foreign":
			f.globalClear = false
		case "acl":
			f.acl = false
		case "hash":
			f.hashes = false
		case "owner":
			f.owner = false
		case "running":
			f.stopped = false
		case "state":
			f.stateID = 0
		}
	}
	if !f.live() || !f.progress.allows(s) {
		return ErrDenied
	}
	return nil
}
func (f *resourceFixture) AppendJournal(s installplan.Step, st string) error {
	if !f.journal {
		return ErrDenied
	}
	if st == "intent" {
		f.lastIntent = s
	}
	return nil
}
func (f *resourceFixture) Apply(s installplan.Step) error {
	if !f.live() || f.lastIntent != s || !f.progress.allows(s) {
		return ErrDenied
	}
	f.operations = append(f.operations, s)
	switch s {
	case installplan.StageProtectedPayload:
		for _, n := range requiredPaths {
			f.staged[n] = true
		}
		f.progress.stageReady = true
	case installplan.ProveFreshStatePath:
		if f.stateID != 0 {
			return ErrDenied
		}
		f.stateID = 456
		f.progress.stateOwned = true
	case installplan.VerifyStagedPayload:
		if f.req.Operation == installplan.Install {
			f.installed = f.staged
			f.staged = map[string]bool{}
			f.progress.targetReady = true
		}
	case installplan.ClaimFixedService:
		f.progress.serviceOwned = true
		f.serviceStart = "demand" // Create only; never Start.
	case installplan.WriteInstallationReceipt:
		f.progress.receiptWritten = true
	case installplan.SwapOwnedPayload:
		f.backup = f.installed
		f.installed = f.staged
		f.staged = map[string]bool{}
		f.progress.swapped = true
		f.progress.targetReady = true
	case installplan.RemoveOwnedService:
		f.progress.serviceRemoved = true
	case installplan.RemoveOwnedPayload:
		for _, n := range requiredPaths {
			if !f.installed[n] {
				return ErrDenied
			}
			delete(f.installed, n)
			f.progress.removed++
		}
	case installplan.RetainOwnedStateReceipt:
		f.retained = true
		f.progress.retainedWritten = true
	}
	return nil
}
func (f *resourceFixture) VerifyAfter(s installplan.Step) error {
	if !f.live() || !f.progress.did(s) {
		return ErrDenied
	}
	return nil
}
func TestFakeSCMFilesACLInstallUpgradeUninstall(t *testing.T) {
	for _, op := range []installplan.Operation{installplan.Install, installplan.Upgrade, installplan.UninstallKeepState} {
		t.Run(string(rune('0'+op)), func(t *testing.T) {
			f := newFixture(t, op)
			r := run(f, f.req)
			if !r.Completed || f.started != 0 || f.foreignTouched != 0 || f.serviceStart != "demand" {
				t.Fatal("unsafe fixture", r)
			}
			switch op {
			case installplan.Install:
				if len(f.installed) != len(requiredPaths) || f.stateID != 456 || !f.progress.receiptWritten {
					t.Fatal("fresh incomplete")
				}
			case installplan.Upgrade:
				if len(f.backup) != len(requiredPaths) || f.stateID != f.oldStateID || !f.progress.receiptWritten {
					t.Fatal("upgrade touched old state")
				}
			case installplan.UninstallKeepState:
				if len(f.installed) != 0 || !f.retained || f.stateID != f.oldStateID || !f.progress.serviceRemoved {
					t.Fatal("uninstall did not retain state")
				}
			}
		})
	}
}
func TestFakeConflictAndTamperNeverMutateForeignObjects(t *testing.T) {
	for _, op := range []installplan.Operation{installplan.Install, installplan.Upgrade, installplan.UninstallKeepState} {
		for _, x := range []string{"foreign", "acl", "hash", "owner", "running", "state"} {
			t.Run(string(rune('0'+op))+x, func(t *testing.T) {
				f := newFixture(t, op)
				switch op {
				case installplan.Install:
					f.injectStep = installplan.ClaimFixedService
				case installplan.Upgrade:
					f.injectStep = installplan.SwapOwnedPayload
				case installplan.UninstallKeepState:
					f.injectStep = installplan.RemoveOwnedService
				}
				f.inject = x
				r := run(f, f.req)
				if r.Completed || f.started != 0 || f.foreignTouched != 0 {
					t.Fatal("tampered fixture succeeded")
				}
				for _, s := range f.operations {
					if s == f.injectStep {
						t.Fatal("mutated after lost proof")
					}
				}
			})
		}
	}
	f := newFixture(t, installplan.Install)
	f.m.Service = installplan.Foreign
	r := run(f, f.req)
	if r.Completed || f.journal || len(f.operations) > 0 {
		t.Fatal("foreign service was touched")
	}
}
func TestPostProofCannotReportUnperformedMutation(t *testing.T) {
	p := progress{op: installplan.Install}
	if p.did(installplan.StageProtectedPayload) || p.did(installplan.ClaimFixedService) || p.did(installplan.WriteInstallationReceipt) || p.did(installplan.Commit) {
		t.Fatal("missing mutation reported complete")
	}
}
