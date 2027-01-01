// SPDX-License-Identifier: BSD-3-Clause
package installplan

import (
	"strings"
	"testing"
)

func h(s string) string { return strings.Repeat(s, 64) }
func pkg() PackageEvidence {
	return PackageEvidence{ProductVersion: Version{0, 5, 0}, CoreVersion: ReviewedCoreVersion, Architecture: "amd64", OwnPublisherAnchor: h("a"), ManifestSigner: h("a"), DaemonDigest: h("b"), UIDigest: h("c"), BridgeDigest: h("d"), WintunDigest: WintunAMD64Digest, DriverLicenseDigest: WintunLicenseDigest, WintunZIP: WintunZIPDigest, WintunVersion: WintunVersion, SourceCommit: UpstreamCommit, ModuleSum: UpstreamModuleSum, ModSum: UpstreamModSum, Toolchain: ToolchainVersion, BuildTag: ApprovedBuildTags, ManifestTrust: true, PayloadTrust: true, DriverOriginalSignature: true, DriverLicenseIncluded: true, UpstreamUnchanged: true, DependencyLockVerified: true, OfficialUpdaterOmitted: true, LocalWebClientOmitted: true}
}
func fresh() MachineEvidence {
	return MachineEvidence{SupportedWindows: true, ElevatedInstallerApproved: true, PolicyVerifiedUnmanaged: true, NoPendingReboot: true, ExclusiveInstallerLock: true, NoCompetingDaemon: true, Service: Absent, ProductFiles: Absent, SharedState: Absent, LegacyState: Absent, ProtectedSocket: Absent, Receipt: Absent, OfficialProduct: Absent}
}
func owned() MachineEvidence {
	m := fresh()
	m.Service = Owned
	m.ProductFiles = Owned
	m.SharedState = Owned
	m.ProtectedSocket = Owned
	m.Receipt = Owned
	m.SafeProgramFilesACL = true
	m.SafeStateACL = true
	m.ExactServiceConfig = true
	m.ReceiptVerified = true
	m.ExistingVersion = Version{0, 4, 0}
	m.ExistingPublisherAnchor = h("a")
	m.ExistingDaemonDigest = h("e")
	m.ReceiptID = h("f")
	return m
}
func contains(p Plan, want Step) bool {
	for _, s := range p.Steps() {
		if s == want {
			return true
		}
	}
	return false
}
func TestFreshPlanDoesNotTouchAnyExistingState(t *testing.T) {
	p, e := Build(Request{Operation: Install, ExplicitConfirm: true}, pkg(), fresh())
	if e != nil || p.Operation() != Install || !contains(p, ClaimFixedService) || contains(p, StopOwnedService) || contains(p, RemoveOwnedService) || contains(p, RemoveOwnedPayload) {
		t.Fatal("unsafe fresh plan")
	}
}
func TestInstallConflictAndUnknownAreNotAbsent(t *testing.T) {
	fields := map[string]func(*MachineEvidence, ObjectState){"service": func(m *MachineEvidence, x ObjectState) { m.Service = x }, "official-product": func(m *MachineEvidence, x ObjectState) { m.OfficialProduct = x }, "product-files": func(m *MachineEvidence, x ObjectState) { m.ProductFiles = x }, "shared-state": func(m *MachineEvidence, x ObjectState) { m.SharedState = x }, "legacy-state": func(m *MachineEvidence, x ObjectState) { m.LegacyState = x }, "protected-pipe": func(m *MachineEvidence, x ObjectState) { m.ProtectedSocket = x }, "receipt": func(m *MachineEvidence, x ObjectState) { m.Receipt = x }}
	for name, change := range fields {
		for _, state := range []ObjectState{Unknown, Owned, Foreign} {
			t.Run(name+string(rune('0'+state)), func(t *testing.T) {
				m := fresh()
				change(&m, state)
				if _, e := Build(Request{Operation: Install, ExplicitConfirm: true}, pkg(), m); e == nil {
					t.Fatal("conflict passed")
				}
			})
		}
	}
}
func TestPackageEvidenceMustMatchPinnedSourceDriverAndPublisher(t *testing.T) {
	changes := map[string]func(*PackageEvidence){"wrong-publisher": func(p *PackageEvidence) { p.ManifestSigner = h("9") }, "manifest-unverified": func(p *PackageEvidence) { p.ManifestTrust = false }, "payload-unverified": func(p *PackageEvidence) { p.PayloadTrust = false }, "wrong-driver-digest": func(p *PackageEvidence) { p.WintunDigest = h("9") }, "wrong-zip": func(p *PackageEvidence) { p.WintunZIP = h("9") }, "wrong-license": func(p *PackageEvidence) { p.DriverLicenseDigest = h("9") }, "no-license": func(p *PackageEvidence) { p.DriverLicenseIncluded = false }, "driver-unsigned": func(p *PackageEvidence) { p.DriverOriginalSignature = false }, "core-fork": func(p *PackageEvidence) { p.UpstreamUnchanged = false }, "wrong-tag": func(p *PackageEvidence) { p.SourceCommit = "wrong" }, "wrong-module": func(p *PackageEvidence) { p.ModuleSum = "wrong" }, "wrong-modfile": func(p *PackageEvidence) { p.ModSum = "wrong" }, "wrong-toolchain": func(p *PackageEvidence) { p.Toolchain = "go1.27.3" }, "updates-enabled": func(p *PackageEvidence) { p.OfficialUpdaterOmitted = false }, "web-manager-not-omitted": func(p *PackageEvidence) { p.LocalWebClientOmitted = false }, "missing-omit-tag": func(p *PackageEvidence) { p.BuildTag = "" }, "wrong-arch": func(p *PackageEvidence) { p.Architecture = "arm64" }, "wrong-version": func(p *PackageEvidence) { p.CoreVersion = "1.106.6" }, "dependencies": func(p *PackageEvidence) { p.DependencyLockVerified = false }}
	for n, f := range changes {
		t.Run(n, func(t *testing.T) {
			p := pkg()
			f(&p)
			if _, e := Build(Request{Operation: Install, ExplicitConfirm: true}, p, fresh()); e == nil {
				t.Fatal("untrusted package")
			}
		})
	}
}
func TestUnmanagedAndExclusiveInstallGate(t *testing.T) {
	for n, f := range map[string]func(*MachineEvidence){"no-elevation-consent": func(m *MachineEvidence) { m.ElevatedInstallerApproved = false }, "policy": func(m *MachineEvidence) { m.PolicyVerifiedUnmanaged = false }, "lock": func(m *MachineEvidence) { m.ExclusiveInstallerLock = false }, "competing": func(m *MachineEvidence) { m.NoCompetingDaemon = false }, "pending-reboot": func(m *MachineEvidence) { m.NoPendingReboot = false }, "unsupported": func(m *MachineEvidence) { m.SupportedWindows = false }} {
		t.Run(n, func(t *testing.T) {
			m := fresh()
			f(&m)
			if _, e := Build(Request{Operation: Install, ExplicitConfirm: true}, pkg(), m); e == nil {
				t.Fatal("gate bypass")
			}
		})
	}
	if _, e := Build(Request{Operation: Install}, pkg(), fresh()); e == nil {
		t.Fatal("no confirmation")
	}
}
func TestUpgradeAndUninstallRequireExactOwnership(t *testing.T) {
	req := Request{Operation: Upgrade, ExplicitConfirm: true, AllowInterruption: true}
	p := pkg()
	m := owned()
	x, e := Build(req, p, m)
	if e != nil || !contains(x, StopOwnedService) || !contains(x, SwapOwnedPayload) || contains(x, ClaimFixedService) || contains(x, RemoveOwnedService) {
		t.Fatal("unsafe upgrade plan")
	}
	changes := map[string]func(*MachineEvidence){"foreign-service": func(m *MachineEvidence) { m.Service = Foreign }, "missing-receipt": func(m *MachineEvidence) { m.Receipt = Absent }, "unknown-receipt": func(m *MachineEvidence) { m.ReceiptVerified = false }, "replaced-files": func(m *MachineEvidence) { m.ProductFiles = Foreign }, "unknown-state": func(m *MachineEvidence) { m.SharedState = Unknown }, "foreign-state": func(m *MachineEvidence) { m.SharedState = Foreign }, "foreign-pipe": func(m *MachineEvidence) { m.ProtectedSocket = Foreign }, "unsafe-files-acl": func(m *MachineEvidence) { m.SafeProgramFilesACL = false }, "unsafe-state-acl": func(m *MachineEvidence) { m.SafeStateACL = false }, "wrong-service-config": func(m *MachineEvidence) { m.ExactServiceConfig = false }, "publisher-change": func(m *MachineEvidence) { m.ExistingPublisherAnchor = h("9") }, "existing-digest-unknown": func(m *MachineEvidence) { m.ExistingDaemonDigest = "" }, "unowned-official-artifact": func(m *MachineEvidence) { m.OfficialProduct = Foreign }, "downgrade": func(m *MachineEvidence) { m.ExistingVersion = Version{0, 6, 0} }, "same-version": func(m *MachineEvidence) { m.ExistingVersion = Version{0, 5, 0} }}
	for n, f := range changes {
		t.Run(n, func(t *testing.T) {
			m := owned()
			f(&m)
			if _, e := Build(req, p, m); e == nil {
				t.Fatal("unsafe upgrade")
			}
		})
	}
	req.AllowInterruption = false
	if _, e := Build(req, p, m); e == nil {
		t.Fatal("unapproved interruption")
	}
	req = Request{Operation: UninstallKeepState, ExplicitConfirm: true, AllowInterruption: true}
	if _, e := Build(req, p, m); e == nil {
		t.Fatal("wrong current uninstall package")
	}
	p.ProductVersion = m.ExistingVersion
	p.DaemonDigest = m.ExistingDaemonDigest
	x, e = Build(req, p, m)
	if e != nil || !contains(x, RetainOwnedStateReceipt) || !contains(x, RemoveOwnedPayload) || !contains(x, RemoveOwnedService) || contains(x, ClaimFixedService) {
		t.Fatal("unsafe uninstall plan")
	}
}
func TestSyntheticTransactionRequiresEveryFreshOrderedProof(t *testing.T) {
	p, _ := Build(Request{Operation: Install, ExplicitConfirm: true}, pkg(), fresh())
	id := h("a")
	tx, _ := Begin(p, id)
	copy := p.Steps()
	copy[0] = RemoveOwnedService // getter cannot change authorized sequence
	for _, s := range p.Steps() {
		if e := tx.Advance(StepProof{s, id, true, true, true, true}); e != nil {
			t.Fatal(e)
		}
	}
	if !tx.Complete() || tx.Advance(StepProof{Commit, id, true, true, true, true}) == nil {
		t.Fatal("duplicate commit")
	}
	for n, change := range map[string]func(*StepProof){"stale": func(s *StepProof) { s.EvidenceFresh = false }, "object-replaced": func(s *StepProof) { s.ExpectedObject = false }, "owner-changed": func(s *StepProof) { s.OwnershipStillExact = false }, "journal-failed": func(s *StepProof) { s.DurableJournal = false }, "wrong-id": func(s *StepProof) { s.TransactionID = h("b") }, "wrong-step": func(s *StepProof) { s.Step = Commit }} {
		t.Run(n, func(t *testing.T) {
			tx, _ := Begin(p, id)
			q := StepProof{VerifyAllEvidence, id, true, true, true, true}
			change(&q)
			if tx.Advance(q) == nil || tx.Complete() || tx.Advance(StepProof{VerifyAllEvidence, id, true, true, true, true}) == nil {
				t.Fatal("failure should permanently halt")
			}
		})
	}
	tx, _ = Begin(p, id)
	tx.Halt()
	if tx.Complete() || tx.Advance(StepProof{VerifyAllEvidence, id, true, true, true, true}) == nil {
		t.Fatal("retry after cancellation")
	}
}
