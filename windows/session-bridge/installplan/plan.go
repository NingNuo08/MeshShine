// SPDX-License-Identifier: BSD-3-Clause
// Package installplan is a pure contract for a future standalone installer.
// It has no OS, SCM, file, network, UAC or driver side effects, and is not
// imported by the shipped frontend or bridge. Evidence is synthetic until a
// separately reviewed elevated installer can prove it from Windows.
package installplan

import (
	"errors"
	"strings"
)

const (
	ServiceName         = "Tailscale"
	ProtectedPipe       = `\\.\pipe\ProtectedPrefix\Administrators\Tailscale\tailscaled`
	StateRelative       = `Tailscale\server-state.conf` // relative to ProgramData, not installer-chosen
	WintunVersion       = "0.14.1"
	WintunZIPDigest     = "07c256185d6ee3652e09fa55c0b673e2624b565e02c4b9091c79ca7d2f24ef51"
	ReviewedCoreVersion = "1.106.7"
	WintunAMD64Digest   = "e5da8447dc2c320edc0fc52fa01885c103de8c118481f683643cacc3220dafce"
	WintunLicenseDigest = "183adac21e7d96c508c8fd34d394b7b6708bc81564ad1bad61ab66143a008cd2"
	UpstreamCommit      = "d2641f8fb86254fe12d145ff57e6846603ef0257"
	UpstreamModuleSum   = "h1:UFEwT20+pFrRzvfAaotA3GboGB36bYE156nZYHG41iI="
	UpstreamModSum      = "h1:08g+sbSF/Fp0Ax7W+vbaiuGBdoy9U8V+9v3ipvgUodU="
	ToolchainVersion    = "go1.27.4"
	ApprovedBuildTags   = "ts_omit_clientupdate,ts_omit_webclient"
)

var ErrDenied = errors.New("standalone installer evidence or authorization insufficient")

// Unknown is intentionally zero. An inaccessible object is never absent.
type ObjectState uint8

const (
	Unknown ObjectState = iota
	Absent
	Owned // proved by authenticated installation receipt AND exact live object evidence
	Foreign
)

type Version struct{ Major, Minor, Patch uint32 }

func (v Version) valid() bool {
	return v != (Version{}) && v.Major <= 65535 && v.Minor <= 65535 && v.Patch <= 65535
}
func (v Version) newerThan(old Version) bool {
	if v.Major != old.Major {
		return v.Major > old.Major
	}
	if v.Minor != old.Minor {
		return v.Minor > old.Minor
	}
	return v.Patch > old.Patch
}
func digest(s string) bool {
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

// Trust anchors must come from the signed installer, never from supplied paths,
// user-controlled registry or the ZIP's own untrusted manifest. No publisher
// key has been issued in this development branch; fixture values are not keys.
type PackageEvidence struct {
	ProductVersion                                                                                                                                                        Version
	CoreVersion, Architecture                                                                                                                                             string
	OwnPublisherAnchor, ManifestSigner, DaemonDigest, UIDigest, BridgeDigest, WintunDigest, DriverLicenseDigest                                                           string
	WintunZIP, WintunVersion, SourceCommit, ModuleSum, ModSum, Toolchain, BuildTag                                                                                        string
	ManifestTrust, PayloadTrust, DriverOriginalSignature, DriverLicenseIncluded, UpstreamUnchanged, DependencyLockVerified, OfficialUpdaterOmitted, LocalWebClientOmitted bool
}

func (p PackageEvidence) valid() bool {
	return p.ProductVersion.valid() && p.CoreVersion == ReviewedCoreVersion && p.Architecture == "amd64" &&
		digest(p.OwnPublisherAnchor) && p.ManifestSigner == p.OwnPublisherAnchor && digest(p.DaemonDigest) && digest(p.UIDigest) &&
		digest(p.BridgeDigest) && p.WintunDigest == WintunAMD64Digest && p.DriverLicenseDigest == WintunLicenseDigest && p.WintunZIP == WintunZIPDigest &&
		p.WintunVersion == WintunVersion && p.ManifestTrust && p.PayloadTrust && p.DriverOriginalSignature && p.DriverLicenseIncluded &&
		p.UpstreamUnchanged && p.DependencyLockVerified && p.SourceCommit == UpstreamCommit && p.ModuleSum == UpstreamModuleSum && p.ModSum == UpstreamModSum && p.Toolchain == ToolchainVersion && p.BuildTag == ApprovedBuildTags && p.OfficialUpdaterOmitted && p.LocalWebClientOmitted
}

// Machine evidence must distinguish the official service, any pre-existing
// official product/file remnants, shared state and legacy state locations,
// and a currently listening pipe. It must never load the state file contents.
// Shared WinTun is detected, but is never installed/uninstalled separately by
// this planner; an existing shared driver is neither ownership nor permission.
type MachineEvidence struct {
	SupportedWindows, ElevatedInstallerApproved, PolicyVerifiedUnmanaged, NoPendingReboot, ExclusiveInstallerLock bool
	Service, ProductFiles, SharedState, LegacyState, ProtectedSocket, Receipt, OfficialProduct                    ObjectState
	SafeProgramFilesACL, SafeStateACL, ExactServiceConfig, NoCompetingDaemon, ReceiptVerified                     bool
	ExistingVersion                                                                                               Version
	ExistingPublisherAnchor, ExistingDaemonDigest, ReceiptID                                                      string
}

func (m MachineEvidence) common() bool {
	return m.SupportedWindows && m.ElevatedInstallerApproved && m.PolicyVerifiedUnmanaged && m.NoPendingReboot && m.ExclusiveInstallerLock && m.NoCompetingDaemon && m.OfficialProduct == Absent && m.LegacyState == Absent
}
func (m MachineEvidence) fresh() bool {
	return m.common() && m.Service == Absent && m.ProductFiles == Absent && m.SharedState == Absent && m.ProtectedSocket == Absent && m.Receipt == Absent
}
func (m MachineEvidence) own(p PackageEvidence) bool {
	return m.common() && m.Service == Owned && m.ProductFiles == Owned && m.SharedState == Owned && m.Receipt == Owned &&
		(m.ProtectedSocket == Owned || m.ProtectedSocket == Absent) && m.SafeProgramFilesACL && m.SafeStateACL && m.ExactServiceConfig && m.ReceiptVerified &&
		m.ExistingVersion.valid() && m.ExistingPublisherAnchor == p.OwnPublisherAnchor && digest(m.ExistingDaemonDigest) && digest(m.ReceiptID)
}

type Operation uint8

const (
	Install Operation = iota + 1
	Upgrade
	UninstallKeepState
)

type Request struct {
	Operation                          Operation
	ExplicitConfirm, AllowInterruption bool
}
type Step uint8

const (
	VerifyAllEvidence Step = iota + 1
	StageProtectedPayload
	ProveFreshStatePath
	VerifyStagedPayload
	ClaimFixedService // no service start; exact fixed name/config only
	WriteInstallationReceipt
	VerifyOwnedService
	StopOwnedService // explicit interruption consent; exact current ownership again
	SwapOwnedPayload
	RemoveOwnedService
	RemoveOwnedPayload
	RetainOwnedStateReceipt
	Commit
)

type Plan struct {
	operation Operation
	steps     []Step
}

func (p Plan) Operation() Operation { return p.operation }
func (p Plan) Steps() []Step        { return append([]Step(nil), p.steps...) }

// Build does not start the service, initialize a new profile, touch shared
// drivers/official registry, export private state or enable auto-login.
func Build(r Request, p PackageEvidence, m MachineEvidence) (Plan, error) {
	if !r.ExplicitConfirm || !p.valid() {
		return Plan{}, ErrDenied
	}
	var steps []Step
	switch r.Operation {
	case Install:
		if !m.fresh() {
			return Plan{}, ErrDenied
		}
		steps = []Step{VerifyAllEvidence, StageProtectedPayload, ProveFreshStatePath, VerifyStagedPayload, ClaimFixedService, WriteInstallationReceipt, Commit}
	case Upgrade:
		if !r.AllowInterruption || !m.own(p) || !p.ProductVersion.newerThan(m.ExistingVersion) {
			return Plan{}, ErrDenied
		}
		steps = []Step{VerifyAllEvidence, StageProtectedPayload, VerifyStagedPayload, VerifyOwnedService, StopOwnedService, SwapOwnedPayload, WriteInstallationReceipt, Commit}
	case UninstallKeepState:
		if !r.AllowInterruption || !m.own(p) || p.ProductVersion != m.ExistingVersion || p.DaemonDigest != m.ExistingDaemonDigest {
			return Plan{}, ErrDenied
		}
		steps = []Step{VerifyAllEvidence, VerifyOwnedService, StopOwnedService, RemoveOwnedService, RemoveOwnedPayload, RetainOwnedStateReceipt, Commit}
	default:
		return Plan{}, ErrDenied
	}
	return Plan{r.Operation, steps}, nil
}

// Every attempted mutation requires a new positive proof tied to the exact
// transaction identity, the expected before/after object, and a durable
// protected journal. The real executor, if ever implemented, must not simply
// populate these flags from its own wishes. Failure can leave a partial
// transaction; do not pretend atomic Windows SCM+filesystem changes.
type StepProof struct {
	Step                                                               Step
	TransactionID                                                      string
	EvidenceFresh, ExpectedObject, OwnershipStillExact, DurableJournal bool
}
type Transaction struct {
	plan   Plan
	id     string
	next   int
	halted bool
}

func Begin(plan Plan, id string) (*Transaction, error) {
	if !digest(id) || len(plan.steps) == 0 || plan.steps[0] != VerifyAllEvidence || plan.steps[len(plan.steps)-1] != Commit {
		return nil, ErrDenied
	}
	return &Transaction{plan: Plan{operation: plan.operation, steps: append([]Step(nil), plan.steps...)}, id: id}, nil
}
func (t *Transaction) Advance(p StepProof) error {
	if t == nil || t.halted || t.next >= len(t.plan.steps) {
		return ErrDenied
	}
	if p.Step != t.plan.steps[t.next] || p.TransactionID != t.id || !p.EvidenceFresh || !p.ExpectedObject || !p.OwnershipStillExact || !p.DurableJournal {
		t.halted = true
		return ErrDenied
	}
	t.next++
	return nil
}
func (t *Transaction) Complete() bool { return t != nil && !t.halted && t.next == len(t.plan.steps) }

// The conservative failure contract is STOP and preserve. A future recovery
// tool may remove only separately proven exact transaction-created files or
// restore a known old executable before it ever starts, but never deletes
// shared state, touches another service/driver, rolls back account data, or
// restarts a daemon automatically. No automatic rollback/retry here.
func (t *Transaction) Halt() {
	if t != nil {
		t.halted = true
	}
}
