// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"crypto/rand"
	"encoding/hex"
	"errors"

	"meshshine.local/windows-session/installplan"
)

// An adapter is a narrowly scoped implementation of the already reviewed
// plan. It must collect actual metadata before/after each exact step. Tests
// use a fake; the Windows adapter never gets invoked by an experiment build.
type adapter interface {
	Acquire() error
	Release()
	Preflight(installplan.Request) (installplan.PackageEvidence, installplan.MachineEvidence, error)
	BeginJournal(string, installplan.Plan) error
	VerifyBefore(installplan.Step) error
	AppendJournal(installplan.Step, string) error
	Apply(installplan.Step) error
	VerifyAfter(installplan.Step) error
}
type Result struct {
	Completed        bool
	TransactionID    string
	LastStep         installplan.Step
	FailedStep       installplan.Step
	RecoveryRequired bool
	Reason           string
}

func run(a adapter, req installplan.Request) Result {
	result := Result{Reason: "Denied before changes"}
	if !req.ExplicitConfirm || a == nil {
		return result
	}
	if a.Acquire() != nil {
		return result
	}
	defer a.Release()
	p, m, e := a.Preflight(req)
	if e != nil {
		return result
	}
	plan, e := installplan.Build(req, p, m)
	if e != nil {
		return result
	}
	var nonce [32]byte
	if _, e = rand.Read(nonce[:]); e != nil {
		return result
	}
	id := hex.EncodeToString(nonce[:])
	result.TransactionID = id
	tx, e := installplan.Begin(plan, id)
	if e != nil {
		return result
	}
	// The exclusive, protected journal itself is the first mutating action.
	// If creation is interrupted, manual recovery may be needed; never clean foreign paths.
	result.RecoveryRequired = true
	if a.BeginJournal(id, plan) != nil {
		result.Reason = "Journal/staging creation incomplete; stop, retain evidence"
		return result
	}
	stop := func(s installplan.Step, why string) Result {
		tx.Halt()
		result.FailedStep = s
		result.Reason = why
		return result
	}
	for _, step := range plan.Steps() {
		if a.VerifyBefore(step) != nil {
			return stop(step, "Fresh ownership or expected state lost; stop")
		}
		if a.AppendJournal(step, "intent") != nil {
			return stop(step, "Journal intent failed; stop")
		}
		if a.Apply(step) != nil {
			return stop(step, "Authorized action failed or has unknown outcome; stop")
		}
		if a.VerifyAfter(step) != nil {
			return stop(step, "Post-action evidence incomplete; stop")
		}
		if a.AppendJournal(step, "verified") != nil {
			return stop(step, "Journal completion failed; stop")
		}
		if tx.Advance(installplan.StepProof{Step: step, TransactionID: id, EvidenceFresh: true, ExpectedObject: true, OwnershipStillExact: true, DurableJournal: true}) != nil {
			return stop(step, "Plan proof mismatch; stop")
		}
		result.LastStep = step
	}
	if tx.Complete() {
		result.Completed = true
		result.RecoveryRequired = false
		if req.Operation == installplan.UninstallKeepState {
			result.Reason = "Verified owned service and payload removed; state and recovery evidence retained"
		} else {
			result.Reason = "Verified local deployment transaction complete; service remains stopped/manual, networking not started"
		}
	}
	return result
}

var errUnavailable = errors.New("experiment build: privileged deployment unavailable")

// Release key is deliberately not configured. A separately audited, genuinely
// signed release must replace these source constants, not a flag/environment.
const productionReleaseEnabled = false
const releasePublicKeyHex = ""

func productionKey() ([]byte, error) {
	if !productionReleaseEnabled {
		return nil, errUnavailable
	}
	b, e := hex.DecodeString(releasePublicKeyHex)
	if e != nil || len(b) != 32 {
		return nil, errUnavailable
	}
	return b, nil
}
