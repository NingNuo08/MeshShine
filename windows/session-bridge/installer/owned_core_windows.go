//go:build windows && amd64

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"golang.org/x/sys/windows"
	"path/filepath"
)

// OwnedCoreEvidence is a fixed-path, read-only snapshot. Callers may compare
// snapshots; trust is never established by accepting a caller-supplied value.
type OwnedCoreEvidence struct {
	Path, Digest, Owner, ReceiptDigest, ManifestDigest string
	Identity                                           Identity
	StateIdentity                                      Identity
}

func (a OwnedCoreEvidence) Same(b OwnedCoreEvidence) bool { return a == b }

// VerifyRunningOwnedCore does not query an account, service pipe, state file,
// network or process. It denies until a real release key has been externally
// authenticated and compiled, independent of the caller or SCM service name.
func VerifyRunningOwnedCore() (OwnedCoreEvidence, error) {
	var no OwnedCoreEvidence
	key, err := productionKey()
	if err != nil {
		return no, ErrDenied
	}
	pf, err := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if err != nil {
		return no, ErrDenied
	}
	pd, err := windows.KnownFolderPath(windows.FOLDERID_ProgramData, 0)
	if err != nil {
		return no, ErrDenied
	}
	root := filepath.Join(pf, product)
	state := filepath.Join(pd, "Tailscale")
	h, id, err := openProtectedDir(root, true)
	if err != nil {
		return no, ErrDenied
	}
	defer windows.CloseHandle(h)
	raw, e := readFileBounded(filepath.Join(root, manifestName), true, true, 65536)
	if e != nil {
		return no, ErrDenied
	}
	sig, e := readFileBounded(filepath.Join(root, signatureName), true, true, 64)
	if e != nil {
		return no, ErrDenied
	}
	m, e := verifyManifest(raw, sig, key)
	if e != nil {
		return no, ErrDenied
	}
	receipt, e := readReceipt(root)
	// The state root is private to SYSTEM/Admin. Do not loosen ACL or elevate
	// to prove it: a denied metadata read is a hard denial of this experiment.
	if e != nil || !receiptMatches(receipt, m) || !completedJournalAt(root, receipt) || receipt.RootID != id ||
		!dirMatches(state, receipt.StateDirID, false) || presenceOf(filepath.Join(state, "syspolicy.json")) != absent ||
		!payloadExact(root, receipt.Files, nil, true) || !treeExact(root, payloadAllowed(receipt.Files, nil, true, false)) {
		return no, ErrDenied
	}
	var daemon InstalledFile
	for _, r := range receipt.Files {
		if r.Path == daemonRelative {
			daemon = r
		}
	}
	if !daemon.Identity.valid() {
		return no, ErrDenied
	}
	path := filepath.Join(root, filepath.FromSlash(daemonRelative))
	scm, e := openFixedService(windows.SERVICE_QUERY_CONFIG | windows.SERVICE_QUERY_STATUS | windows.READ_CONTROL)
	if e != nil {
		return no, ErrDenied
	}
	defer windows.CloseServiceHandle(scm)
	if !exactServiceHandleState(scm, path, receipt.Service.OwnerID, true) {
		return no, ErrDenied
	}
	rb, e := readFileBounded(filepath.Join(root, receiptName), true, true, 65536)
	if e != nil {
		return no, ErrDenied
	}
	r2, e := readReceipt(root)
	if e != nil || !sameReceipt(receipt, r2) {
		return no, ErrDenied
	}
	return OwnedCoreEvidence{Path: path, Digest: daemon.SHA256, Owner: receipt.Service.OwnerID, ReceiptDigest: digest(rb), ManifestDigest: digest(raw), Identity: daemon.Identity, StateIdentity: receipt.StateDirID}, nil
}

// VerifyFreshFirstLoginHost narrows running-owned evidence to an original
// fresh installation with no disk environment/config policy marker. It
// cannot attest process environment or VM history alone; the independent lab
// gate remains false until that has been verified outside the app.
func VerifyFreshFirstLoginHost() (OwnedCoreEvidence, error) {
	proof, e := VerifyRunningOwnedCore()
	if e != nil {
		return OwnedCoreEvidence{}, ErrDenied
	}
	root := filepath.Dir(filepath.Dir(proof.Path))
	pd, e := windows.KnownFolderPath(windows.FOLDERID_ProgramData, 0)
	if e != nil {
		return OwnedCoreEvidence{}, ErrDenied
	}
	state := filepath.Join(pd, "Tailscale")
	if presenceOf(filepath.Join(state, "tailscaled-env.txt")) != absent || presenceOf(filepath.Join(state, "syspolicy.json")) != absent {
		return OwnedCoreEvidence{}, ErrDenied
	}
	r, e := readReceipt(root)
	if e != nil || r.TransactionID != r.Service.OwnerID {
		return OwnedCoreEvidence{}, ErrDenied
	}
	raw, e := readFileBounded(filepath.Join(root, journalName), true, true, 65536)
	if e != nil || !completedJournal(raw, r) {
		return OwnedCoreEvidence{}, ErrDenied
	}
	return proof, nil
}
