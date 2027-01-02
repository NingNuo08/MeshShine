//go:build windows && amd64

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"golang.org/x/sys/windows"
	"os"
	"path/filepath"
	"strings"
	"unsafe"
)

// OwnedCoreEvidence is a fixed-path, read-only snapshot. Callers may compare
// snapshots; trust is never established by accepting a caller-supplied value.
type OwnedCoreEvidence struct {
	Path, Digest, Owner, ReceiptDigest, ManifestDigest string
	Identity                                           Identity
	StateIdentity                                      Identity
}

func (a OwnedCoreEvidence) Same(b OwnedCoreEvidence) bool { return a == b }

// ownedPackageProof contains public/non-secret install evidence only. It is
// never an authority by itself: the private state directory and marker proof
// must also be obtained. A caller may not provide a path, signer or receipt.
type ownedPackageProof struct {
	core      OwnedCoreEvidence
	statePath string
	running   bool
}

// The actual adjacent session bridge (WPF embeds its SHA, not its EXE)
// must be the fixed protected installed file recorded in the manifest and
// receipt, not an arbitrary copy of the same signed bytes in a user folder.
func verifyCurrentBridgeImage(m VerifiedManifest, root string, r Receipt) bool {
	const rel = "Client/MeshShine.Session.exe"
	rec, ok := m.manifest.record(rel)
	if !ok {
		return false
	}
	var expectedID Identity
	for _, f := range r.Files {
		if f.Path == rel {
			expectedID = f.Identity
		}
	}
	if !expectedID.valid() {
		return false
	}
	expected := pathFor(root, rel)
	self, e := os.Executable()
	if e != nil || !localPath(self) || !strings.EqualFold(self, expected) {
		return false
	}
	buf := make([]uint16, 32768)
	n := uint32(len(buf))
	if windows.QueryFullProcessImageName(windows.CurrentProcess(), 0, &buf[0], &n) != nil || n == 0 || n >= uint32(len(buf)) {
		return false
	}
	current := windows.UTF16ToString(buf[:n])
	if !localPath(current) || !strings.EqualFold(self, current) {
		return false
	}
	f, id, e := openFile(current, true, true)
	if e != nil {
		return false
	}
	defer f.Close()
	return id == expectedID && verifySignedFile(f, current, rec)
}
func collectOwnedPackage() (ownedPackageProof, string) {
	var no ownedPackageProof
	key, err := productionKey()
	if err != nil {
		return no, ownedHeld
	}
	pf, err := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if err != nil {
		return no, ownedUntrusted
	}
	pd, err := windows.KnownFolderPath(windows.FOLDERID_ProgramData, 0)
	if err != nil {
		return no, ownedUntrusted
	}
	root := filepath.Join(pf, product)
	state := filepath.Join(pd, "Tailscale")
	switch presenceOf(root) {
	case absent:
		return no, ownedUnavailable
	case present:
	default:
		return no, ownedUntrusted
	}
	h, id, err := openProtectedDir(root, true)
	if err != nil {
		return no, ownedUntrusted
	}
	defer windows.CloseHandle(h)
	raw, e := readFileBounded(filepath.Join(root, manifestName), true, true, 65536)
	if e != nil {
		return no, ownedUntrusted
	}
	sig, e := readFileBounded(filepath.Join(root, signatureName), true, true, 64)
	if e != nil {
		return no, ownedUntrusted
	}
	m, e := verifyManifest(raw, sig, key)
	if e != nil {
		return no, ownedUntrusted
	}
	r, e := readReceipt(root)
	if e != nil || !receiptMatches(r, m) || !completedJournalAt(root, r) || r.RootID != id || !verifyCurrentBridgeImage(m, root, r) ||
		!payloadExact(root, r.Files, nil, true) || !treeExact(root, payloadAllowed(r.Files, nil, true, false)) {
		return no, ownedUntrusted
	}
	var daemon InstalledFile
	for _, f := range r.Files {
		if f.Path == daemonRelative {
			daemon = f
		}
	}
	if !daemon.Identity.valid() {
		return no, ownedUntrusted
	}
	path := filepath.Join(root, filepath.FromSlash(daemonRelative))
	scm, e := openFixedService(windows.SERVICE_QUERY_CONFIG | windows.SERVICE_QUERY_STATUS | windows.READ_CONTROL)
	if e != nil {
		return no, ownedUntrusted
	}
	defer windows.CloseServiceHandle(scm)
	var stateInfo windows.SERVICE_STATUS_PROCESS
	var n uint32
	if windows.QueryServiceStatusEx(scm, windows.SC_STATUS_PROCESS_INFO, (*byte)(unsafe.Pointer(&stateInfo)), uint32(unsafe.Sizeof(stateInfo)), &n) != nil {
		return no, ownedUntrusted
	}
	running := stateInfo.CurrentState == windows.SERVICE_RUNNING && stateInfo.ProcessId != 0
	stopped := stateInfo.CurrentState == windows.SERVICE_STOPPED && stateInfo.ProcessId == 0
	if !running && !stopped || !exactServiceHandleState(scm, path, r.Service.OwnerID, running) {
		return no, ownedUntrusted
	}
	rb, e := readFileBounded(filepath.Join(root, receiptName), true, true, 65536)
	if e != nil {
		return no, ownedUntrusted
	}
	r2, e := readReceipt(root)
	if e != nil || !sameReceipt(r, r2) || !exactServiceHandleState(scm, path, r.Service.OwnerID, running) {
		return no, ownedUntrusted
	}
	core := OwnedCoreEvidence{Path: path, Digest: daemon.SHA256, Owner: r.Service.OwnerID, ReceiptDigest: digest(rb), ManifestDigest: digest(raw), Identity: daemon.Identity, StateIdentity: r.StateDirID}
	return ownedPackageProof{core: core, statePath: state, running: running}, ""
}

// The private state directory must match its recorded identity/ACL and
// neither policy nor environment config may be silently treated as absent.
// Ordinary denied metadata is HOLD; do not grant broad access or elevate UI.
func privateStateVerified(p ownedPackageProof) bool {
	return dirMatches(p.statePath, p.core.StateIdentity, false) &&
		presenceOf(filepath.Join(p.statePath, "syspolicy.json")) == absent
}

// ProbeOwnedPreflight is a read-only, coarse result for the fixed embedded
// bridge. It never opens LocalAPI, starts a service, reads state contents,
// launches a browser, or returns path/account/identity metadata.
func ProbeOwnedPreflight() OwnedPreflight {
	if _, e := productionKey(); e != nil {
		return decideOwnedPreflight(false, "", false, false, false)
	}
	p, code := collectOwnedPackage()
	if code != "" {
		return decideOwnedPreflight(true, code, false, false, false)
	}
	return decideOwnedPreflight(true, "", true, privateStateVerified(p), p.running)
}

// VerifyRunningOwnedCore preserves the full positive native proof gate.
// Public-only verification is insufficient for a live owned session.
func VerifyRunningOwnedCore() (OwnedCoreEvidence, error) {
	p, code := collectOwnedPackage()
	if code != "" || !p.running || !privateStateVerified(p) {
		return OwnedCoreEvidence{}, ErrDenied
	}
	return p.core, nil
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
