// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"crypto/ed25519"
	"encoding/json"
	"meshshine.local/windows-session/installplan"
	"strings"
	"testing"
)

func hash(x string) string { return strings.Repeat(x, 64) }
func manifestFixture() ReleaseManifest {
	m := ReleaseManifest{Schema: 1, Product: product, Version: installplan.Version{Major: 0, Minor: 5, Patch: 0}, CoreVersion: installplan.ReviewedCoreVersion, Architecture: "amd64", SourceCommit: installplan.UpstreamCommit, ModuleSum: installplan.UpstreamModuleSum, ModSum: installplan.UpstreamModSum, Toolchain: installplan.ToolchainVersion, BuildTags: installplan.ApprovedBuildTags, UnsignedCoreSHA256: fixedUnsignedCore, InstallerSHA256: hash("a"), WintunVersion: installplan.WintunVersion, WintunZIP: installplan.WintunZIPDigest, FrontendCompatible: true}
	for _, p := range requiredPaths {
		r := FileRecord{p, 4, hash("b")}
		if p == "Core/wintun.dll" {
			r.Bytes = 427552
			r.SHA256 = installplan.WintunAMD64Digest
		}
		if p == "Core/WINTUN-LICENSE.txt" {
			r.Bytes = 5431
			r.SHA256 = installplan.WintunLicenseDigest
		}
		m.Files = append(m.Files, r)
	}
	return m
}
func verifiedFixture(t *testing.T) VerifiedManifest {
	pub, priv, e := ed25519.GenerateKey(nil)
	if e != nil {
		t.Fatal(e)
	}
	b, _ := json.Marshal(manifestFixture())
	m, e := verifyManifest(b, ed25519.Sign(priv, b), pub)
	if e != nil {
		t.Fatal(e)
	}
	return m
}
func TestCanonicalManifestSignatureAndPinnedPayload(t *testing.T) {
	pub, priv, _ := ed25519.GenerateKey(nil)
	raw, _ := json.Marshal(manifestFixture())
	sig := ed25519.Sign(priv, raw)
	if _, e := verifyManifest(raw, sig, pub); e != nil {
		t.Fatal(e)
	}
	for name, alter := range map[string]func(*ReleaseManifest){"old-ui": func(m *ReleaseManifest) { m.FrontendCompatible = false }, "core": func(m *ReleaseManifest) { m.UnsignedCoreSHA256 = hash("9") }, "tag": func(m *ReleaseManifest) { m.BuildTags = "" }, "arch": func(m *ReleaseManifest) { m.Architecture = "arm64" }, "path": func(m *ReleaseManifest) { m.Files[0].Path = "../file" }, "duplicate": func(m *ReleaseManifest) { m.Files[0] = m.Files[1] }, "dll": func(m *ReleaseManifest) { m.Files[9].SHA256 = hash("9") }, "missing": func(m *ReleaseManifest) { m.Files = m.Files[:9] }} {
		t.Run(name, func(t *testing.T) {
			m := manifestFixture()
			alter(&m)
			bad, _ := json.Marshal(m)
			if _, e := verifyManifest(bad, ed25519.Sign(priv, bad), pub); e == nil {
				t.Fatal("unsafe manifest accepted")
			}
		})
	}
	altered := append([]byte(" "), raw...)
	if _, e := verifyManifest(altered, ed25519.Sign(priv, altered), pub); e == nil {
		t.Fatal("noncanonical accepted")
	}
	sig[0] ^= 1
	if _, e := verifyManifest(raw, sig, pub); e == nil {
		t.Fatal("tamper accepted")
	}
	if _, e := productionKey(); e == nil {
		t.Fatal("experiment key enabled")
	}
}
func TestReceiptRequiresExactSignedManifestAndUniqueFileIDs(t *testing.T) {
	m := verifiedFixture(t)
	r := Receipt{Schema: 1, Product: product, Status: "complete", TransactionID: hash("c"), ReleaseManifestSHA256: digest(m.raw), PublisherKeySHA256: m.keySHA, ProductVersion: m.manifest.Version, RootID: Identity{1, 1}, StateDirID: Identity{2, 1}, Service: expectedService(hash("c"))}
	for i, f := range m.manifest.Files {
		r.Files = append(r.Files, InstalledFile{f, Identity{1, uint64(i + 2)}})
	}
	if !receiptMatches(r, m) {
		t.Fatal("valid receipt denied")
	}
	r.Files[0].Identity = r.Files[1].Identity
	if receiptMatches(r, m) {
		t.Fatal("hardlink identity accepted")
	}
	r.Files[0].Identity = Identity{1, 2}
	r.Status = "uninstalled-retain-state"
	if receiptMatches(r, m) {
		t.Fatal("retained receipt accepted")
	}
}
func freshMachine() installplan.MachineEvidence {
	return installplan.MachineEvidence{SupportedWindows: true, ElevatedInstallerApproved: true, PolicyVerifiedUnmanaged: true, NoPendingReboot: true, ExclusiveInstallerLock: true, Service: installplan.Absent, ProductFiles: installplan.Absent, SharedState: installplan.Absent, LegacyState: installplan.Absent, ProtectedSocket: installplan.Absent, Receipt: installplan.Absent, OfficialProduct: installplan.Absent, NoCompetingDaemon: true}
}

type fakeAdapter struct {
	p        installplan.PackageEvidence
	m        installplan.MachineEvidence
	errAt    string
	events   []string
	applied  []installplan.Step
	released bool
}

func (f *fakeAdapter) event(x string) error {
	f.events = append(f.events, x)
	if f.errAt == x {
		return ErrDenied
	}
	return nil
}
func (f *fakeAdapter) Acquire() error { return f.event("lock") }
func (f *fakeAdapter) Release()       { f.released = true }
func (f *fakeAdapter) Preflight(installplan.Request) (installplan.PackageEvidence, installplan.MachineEvidence, error) {
	return f.p, f.m, f.event("preflight")
}
func (f *fakeAdapter) BeginJournal(string, installplan.Plan) error      { return f.event("begin") }
func ev(s installplan.Step, k string) string                            { return k + string(rune('a'+s)) }
func (f *fakeAdapter) VerifyBefore(s installplan.Step) error            { return f.event(ev(s, "before")) }
func (f *fakeAdapter) AppendJournal(s installplan.Step, k string) error { return f.event(ev(s, k)) }
func (f *fakeAdapter) Apply(s installplan.Step) error {
	f.applied = append(f.applied, s)
	return f.event(ev(s, "apply"))
}
func (f *fakeAdapter) VerifyAfter(s installplan.Step) error { return f.event(ev(s, "after")) }
func TestTransactionStopsOnEveryFailureAndRejectsForeignBeforeJournal(t *testing.T) {
	p := verifiedFixture(t).packageEvidence(true, true)
	req := installplan.Request{Operation: installplan.Install, ExplicitConfirm: true}
	plan, e := installplan.Build(req, p, freshMachine())
	if e != nil {
		t.Fatal(e)
	}
	f := &fakeAdapter{p: p, m: freshMachine()}
	r := run(f, req)
	if !r.Completed || r.RecoveryRequired || !f.released || len(f.applied) != len(plan.Steps()) {
		t.Fatal("complete fixture failed", r)
	}
	for _, event := range f.events {
		t.Run(event, func(t *testing.T) {
			bad := &fakeAdapter{p: p, m: freshMachine(), errAt: event}
			r := run(bad, req)
			if r.Completed {
				t.Fatal("failure reported success")
			}
			if j := len(bad.events); j == 0 || bad.events[j-1] != event {
				t.Fatal("continued after failure")
			}
		})
	}
	bad := &fakeAdapter{p: p, m: freshMachine()}
	bad.m.Service = installplan.Foreign
	if r := run(bad, req); r.Completed || r.RecoveryRequired || len(bad.events) != 2 {
		t.Fatal("foreign service mutation")
	}
	bad = &fakeAdapter{p: p, m: freshMachine()}
	if r := run(bad, installplan.Request{Operation: installplan.Install}); r.Completed || len(bad.events) != 0 {
		t.Fatal("unconfirmed work")
	}
}
