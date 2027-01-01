// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"bytes"
	"encoding/json"
	"meshshine.local/windows-session/installplan"
	"testing"
)

func TestJournalMustBeFullyCommittedBeforeReceiptIsAuthority(t *testing.T) {
	r := Receipt{Status: "complete", TransactionID: hash("a"), ReleaseManifestSHA256: hash("b")}
	h := journalHeader{1, r.TransactionID, installplan.Install, "initialized", r.ReleaseManifestSHA256}
	var buf bytes.Buffer
	write := func(x any) { v, _ := json.Marshal(x); buf.Write(v); buf.WriteByte('\n') }
	write(h)
	steps := []installplan.Step{installplan.VerifyAllEvidence, installplan.StageProtectedPayload, installplan.ProveFreshStatePath, installplan.VerifyStagedPayload, installplan.ClaimFixedService, installplan.WriteInstallationReceipt, installplan.Commit}
	for _, s := range steps {
		write(journalStep{s, "intent"})
		if completedJournal(buf.Bytes(), r) {
			t.Fatal("unverified step accepted")
		}
		write(journalStep{s, "verified"})
		if s != installplan.Commit && completedJournal(buf.Bytes(), r) {
			t.Fatal("partial transaction accepted")
		}
	}
	if !completedJournal(buf.Bytes(), r) {
		t.Fatal("completed journal denied")
	}
	r.TransactionID = hash("c")
	if completedJournal(buf.Bytes(), r) {
		t.Fatal("wrong owner transaction accepted")
	}
	r.TransactionID = h.ID
	r.Status = "uninstalled-retain-state"
	if completedJournal(buf.Bytes(), r) {
		t.Fatal("retained receipt accepted")
	}
}
