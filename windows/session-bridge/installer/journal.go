// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"bytes"
	"meshshine.local/windows-session/installplan"
)

type journalHeader struct {
	Schema      int                   `json:"schema"`
	ID          string                `json:"transaction_id"`
	Operation   installplan.Operation `json:"operation"`
	Stage       string                `json:"stage"`
	ManifestSHA string                `json:"manifest_sha256"`
}
type journalStep struct {
	Step   installplan.Step `json:"step"`
	Status string           `json:"status"`
}

// A written receipt alone is not enough after a crash. Only the exact
// durable verified step sequence through Commit makes an install/upgrade
// eligible for subsequent ownership checks. Retained uninstalls are not
// reinstallation authority. No journal line contains account/state data.
func completedJournal(raw []byte, r Receipt) bool {
	if r.Status != "complete" || len(raw) == 0 || len(raw) > 65536 || raw[len(raw)-1] != '\n' {
		return false
	}
	lines := bytes.Split(raw[:len(raw)-1], []byte{'\n'})
	if len(lines) < 3 {
		return false
	}
	var h journalHeader
	if !canonicalDecode(lines[0], 65536, &h) || h.Schema != 1 || h.ID != r.TransactionID || h.Stage != "initialized" || h.ManifestSHA != r.ReleaseManifestSHA256 {
		return false
	}
	var steps []installplan.Step
	switch h.Operation {
	case installplan.Install:
		steps = []installplan.Step{installplan.VerifyAllEvidence, installplan.StageProtectedPayload, installplan.ProveFreshStatePath, installplan.VerifyStagedPayload, installplan.ClaimFixedService, installplan.WriteInstallationReceipt, installplan.Commit}
	case installplan.Upgrade:
		steps = []installplan.Step{installplan.VerifyAllEvidence, installplan.StageProtectedPayload, installplan.VerifyStagedPayload, installplan.VerifyOwnedService, installplan.StopOwnedService, installplan.SwapOwnedPayload, installplan.WriteInstallationReceipt, installplan.Commit}
	default:
		return false
	}
	if len(lines) != 1+len(steps)*2 {
		return false
	}
	for i, s := range steps {
		var a, b journalStep
		if !canonicalDecode(lines[i*2+1], 1024, &a) || !canonicalDecode(lines[i*2+2], 1024, &b) || a.Step != s || b.Step != s || a.Status != "intent" || b.Status != "verified" {
			return false
		}
	}
	return true
}
