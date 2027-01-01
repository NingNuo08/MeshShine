// SPDX-License-Identifier: BSD-3-Clause
package installer

import "meshshine.local/windows-session/installplan"

// Shared step transition gate used by both actual Windows adapter and fake
// SCM/file/ACL fixture. It does not prove ownership by itself: both adapters
// must separately verify the actual objects before and after every action.
type progress struct {
	op                                                                                                          installplan.Operation
	allowInterruption                                                                                           bool
	stageReady, stateOwned, targetReady, serviceOwned, receiptWritten, swapped, serviceRemoved, retainedWritten bool
	removed, oldCount                                                                                           int
}

func (p progress) allows(s installplan.Step) bool {
	switch s {
	case installplan.VerifyAllEvidence:
		return true
	case installplan.StageProtectedPayload:
		return !p.stageReady && p.op != installplan.UninstallKeepState
	case installplan.ProveFreshStatePath:
		return p.op == installplan.Install && p.stageReady && !p.stateOwned
	case installplan.VerifyStagedPayload:
		return p.stageReady && !p.targetReady
	case installplan.ClaimFixedService:
		return p.op == installplan.Install && p.targetReady && p.stateOwned && !p.serviceOwned
	case installplan.VerifyOwnedService, installplan.StopOwnedService:
		return p.op != installplan.Install && p.serviceOwned && !p.serviceRemoved && p.allowInterruption && !p.targetReady
	case installplan.SwapOwnedPayload:
		return p.op == installplan.Upgrade && p.stageReady && !p.swapped && !p.targetReady && p.serviceOwned
	case installplan.WriteInstallationReceipt:
		return p.targetReady && !p.receiptWritten && p.serviceOwned
	case installplan.RemoveOwnedService:
		return p.op == installplan.UninstallKeepState && p.serviceOwned && !p.serviceRemoved
	case installplan.RemoveOwnedPayload:
		return p.op == installplan.UninstallKeepState && p.serviceRemoved && p.removed == 0 && p.oldCount > 0
	case installplan.RetainOwnedStateReceipt:
		return p.op == installplan.UninstallKeepState && p.serviceRemoved && p.removed == p.oldCount && p.oldCount > 0 && !p.retainedWritten
	case installplan.Commit:
		if p.op == installplan.UninstallKeepState {
			return p.serviceRemoved && p.retainedWritten
		}
		return p.receiptWritten && p.serviceOwned
	}
	return false
}
func (p progress) did(s installplan.Step) bool {
	switch s {
	case installplan.VerifyAllEvidence, installplan.VerifyOwnedService, installplan.StopOwnedService:
		return true
	case installplan.StageProtectedPayload:
		return p.stageReady
	case installplan.ProveFreshStatePath:
		return p.stateOwned
	case installplan.VerifyStagedPayload:
		if p.op == installplan.Install {
			return p.targetReady
		}
		return p.stageReady
	case installplan.ClaimFixedService:
		return p.serviceOwned && !p.serviceRemoved
	case installplan.SwapOwnedPayload:
		return p.swapped && p.targetReady
	case installplan.WriteInstallationReceipt:
		return p.receiptWritten
	case installplan.RemoveOwnedService:
		return p.serviceRemoved
	case installplan.RemoveOwnedPayload:
		return p.oldCount > 0 && p.removed == p.oldCount
	case installplan.RetainOwnedStateReceipt:
		return p.retainedWritten
	case installplan.Commit:
		return p.allows(s)
	}
	return false
}
