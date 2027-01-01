//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"bytes"
	"crypto/ed25519"
	"encoding/json"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
	"meshshine.local/windows-session/installplan"
)

const journalName = "install-journal.jsonl"
const retainedReceiptName = "install-receipt.original-retained.json"

type lockedDir struct {
	path        string
	h           windows.Handle
	id          Identity
	allowCreate bool
}
type winAdapter struct {
	serviceOwnerID                                                                                  string
	key                                                                                             ed25519.PublicKey
	req                                                                                             installplan.Request
	verified                                                                                        VerifiedManifest
	sourceFiles                                                                                     map[string]*os.File
	selfFile                                                                                        *os.File
	program, data                                                                                   lockedDir
	mutex                                                                                           windows.Handle
	target, state, stage, backup, journalRoot, txid                                                 string
	stageID, targetID, stateID, journalID                                                           Identity
	newFiles                                                                                        []InstalledFile
	oldReceipt                                                                                      Receipt
	oldManifest                                                                                     VerifiedManifest
	journal                                                                                         *os.File
	serviceOwned, stageReady, targetReady, receiptWritten, swapped, serviceRemoved, retainedWritten bool
	removed                                                                                         map[string]bool
}

func newWinAdapter(key ed25519.PublicKey) *winAdapter {
	return &winAdapter{key: bytes.Clone(key), sourceFiles: map[string]*os.File{}, removed: map[string]bool{}}
}
func (w *winAdapter) Acquire() error {
	if !productionReleaseEnabled || len(w.key) != ed25519.PublicKeySize || !explicitlyElevatedUser() || !nativeWindowsSupported() {
		return ErrDenied
	}
	sd, e := windows.SecurityDescriptorFromString("O:BAG:BAD:P(A;;GA;;;SY)(A;;GA;;;BA)")
	if e != nil {
		return ErrDenied
	}
	sa := windows.SecurityAttributes{Length: uint32(unsafe.Sizeof(windows.SecurityAttributes{})), SecurityDescriptor: sd}
	name, _ := windows.UTF16PtrFromString(`Global\MeshShine.StandaloneSetup.v1`)
	h, e := windows.CreateMutex(&sa, true, name)
	runtime.KeepAlive(sd)
	if e != nil || h == 0 {
		if h != 0 {
			windows.CloseHandle(h)
		}
		return ErrDenied
	}
	w.mutex = h
	return nil
}
func (w *winAdapter) Release() {
	for _, f := range w.sourceFiles {
		_ = f.Close()
	}
	w.sourceFiles = nil
	if w.selfFile != nil {
		_ = w.selfFile.Close()
	}
	if w.journal != nil {
		_ = w.journal.Close()
	}
	if w.program.h != 0 {
		_ = windows.CloseHandle(w.program.h)
	}
	if w.data.h != 0 {
		_ = windows.CloseHandle(w.data.h)
	}
	if w.mutex != 0 {
		_ = windows.ReleaseMutex(w.mutex)
		_ = windows.CloseHandle(w.mutex)
	}
}
func lockParent(path string, allowCreate bool) (lockedDir, error) {
	h, id, e := openHandle(path, true, false)
	if e != nil {
		return lockedDir{}, e
	}
	if !safeParentACL(h, allowCreate) {
		windows.CloseHandle(h)
		return lockedDir{}, ErrDenied
	}
	return lockedDir{path, h, id, allowCreate}, nil
}
func (d lockedDir) still() bool {
	id, e := identity(d.h, d.path, true)
	return e == nil && id == d.id && safeParentACL(d.h, d.allowCreate) && noReparseExisting(d.path)
}
func pathFor(root, rel string) string { return filepath.Join(root, filepath.FromSlash(rel)) }
func readFileBounded(path string, protect, users bool, max int64) ([]byte, error) {
	f, _, e := openFile(path, protect, users)
	if e != nil {
		return nil, e
	}
	defer f.Close()
	return readLimited(f, max)
}
func verifySignedFile(f *os.File, path string, r FileRecord) bool {
	return verifyRecord(f, r) && (!strings.HasSuffix(strings.ToLower(r.Path), ".exe") && !strings.HasSuffix(strings.ToLower(r.Path), ".dll") || authValid(f, path))
}
func (w *winAdapter) verifyRelease() error {
	exe, e := os.Executable()
	if e != nil || !localPath(exe) {
		return ErrDenied
	}
	root := filepath.Dir(exe)
	raw, e := readFileBounded(filepath.Join(root, manifestName), false, false, 65536)
	if e != nil {
		return e
	}
	sig, e := readFileBounded(filepath.Join(root, signatureName), false, false, 64)
	if e != nil {
		return e
	}
	m, e := verifyManifest(raw, sig, w.key)
	if e != nil {
		return e
	}
	f, _, e := openFile(exe, false, false)
	if e != nil {
		return e
	}
	w.selfFile = f
	s, e := f.Stat()
	if e != nil || s.Size() <= 0 {
		return ErrDenied
	}
	if h, e := hashFile(f, s.Size()); e != nil || h != m.manifest.InstallerSHA256 || !authValid(f, exe) {
		return ErrDenied
	}
	for _, r := range m.manifest.Files {
		p := pathFor(filepath.Join(root, "payload"), r.Path)
		f, _, e := openFile(p, false, false)
		if e != nil {
			return e
		}
		w.sourceFiles[r.Path] = f
		if !verifySignedFile(f, p, r) {
			return ErrDenied
		}
	}
	w.verified = m
	return nil
}
func dirMatches(path string, id Identity, users bool) bool {
	h, actual, e := openProtectedDir(path, users)
	if e != nil {
		return false
	}
	windows.CloseHandle(h)
	return actual == id
}
func treeExact(root string, allowed map[string]bool) bool {
	entries, e := os.ReadDir(root)
	if e != nil || len(entries) > 32 {
		return false
	}
	actual := map[string]bool{}
	for _, x := range entries {
		n := x.Name()
		if n == "Core" || n == "Client" {
			if !x.IsDir() {
				return false
			}
			p := filepath.Join(root, n)
			h, _, e := openProtectedDir(p, true)
			if e != nil {
				return false
			}
			windows.CloseHandle(h)
			actual[n+"/"] = true
			children, e := os.ReadDir(p)
			if e != nil || len(children) > 24 {
				return false
			}
			for _, c := range children {
				if c.IsDir() || !noReparseExisting(filepath.Join(p, c.Name())) {
					return false
				}
				actual[n+"/"+c.Name()] = true
			}
		} else {
			if x.IsDir() || !noReparseExisting(filepath.Join(root, n)) {
				return false
			}
			actual[n] = true
		}
	}
	if len(actual) != len(allowed) {
		return false
	}
	for n := range actual {
		if !allowed[n] {
			return false
		}
	}
	return true
}
func payloadAllowed(files []InstalledFile, removed map[string]bool, receipt, retained bool) map[string]bool {
	x := map[string]bool{"Core/": true, "Client/": true, manifestName: true, signatureName: true, journalName: true}
	for _, r := range files {
		if !removed[r.Path] {
			x[r.Path] = true
		}
	}
	if receipt {
		x[receiptName] = true
	}
	if retained {
		x[retainedReceiptName] = true
	}
	return x
}
func payloadExact(root string, records []InstalledFile, removed map[string]bool, verifySignature bool) bool {
	for _, r := range records {
		p := pathFor(root, r.Path)
		if removed[r.Path] {
			if presenceOf(p) != absent {
				return false
			}
			continue
		}
		f, id, e := openFile(p, true, true)
		if e != nil {
			return false
		}
		ok := id == r.Identity && verifyRecord(f, r.FileRecord)
		if ok && verifySignature {
			ok = verifySignedFile(f, p, r.FileRecord)
		}
		f.Close()
		if !ok {
			return false
		}
	}
	return true
}
func manifestExact(root string, m VerifiedManifest) bool {
	b, e := readFileBounded(filepath.Join(root, manifestName), true, true, 65536)
	if e != nil || !bytes.Equal(b, m.raw) {
		return false
	}
	s, e := readFileBounded(filepath.Join(root, signatureName), true, true, 64)
	return e == nil && bytes.Equal(s, m.signature)
}
func readReceipt(root string) (Receipt, error) {
	var r Receipt
	b, e := readFileBounded(filepath.Join(root, receiptName), true, true, 65536)
	if e != nil || !canonicalDecode(b, 65536, &r) {
		return Receipt{}, ErrDenied
	}
	return r, nil
}
func sameReceipt(a, b Receipt) bool {
	x, _ := json.Marshal(a)
	y, _ := json.Marshal(b)
	return bytes.Equal(x, y)
}
func completedJournalAt(root string, r Receipt) bool {
	raw, e := readFileBounded(filepath.Join(root, journalName), true, true, 65536)
	return e == nil && completedJournal(raw, r)
}
func (w *winAdapter) readOwned() error {
	h, id, e := openProtectedDir(w.target, true)
	if e != nil {
		return e
	}
	windows.CloseHandle(h)
	raw, e := readFileBounded(filepath.Join(w.target, manifestName), true, true, 65536)
	if e != nil {
		return e
	}
	sig, e := readFileBounded(filepath.Join(w.target, signatureName), true, true, 64)
	if e != nil {
		return e
	}
	m, e := verifyManifest(raw, sig, w.key)
	if e != nil {
		return e
	}
	r, e := readReceipt(w.target)
	if e != nil || !receiptMatches(r, m) || !completedJournalAt(w.target, r) || r.RootID != id || !dirMatches(w.state, r.StateDirID, false) || presenceOf(filepath.Join(w.state, "syspolicy.json")) != absent || !payloadExact(w.target, r.Files, nil, true) || !treeExact(w.target, payloadAllowed(r.Files, nil, true, false)) || !exactService(pathFor(w.target, daemonRelative), r.Service.OwnerID) {
		return ErrDenied
	}
	w.oldReceipt = r
	w.serviceOwnerID = r.Service.OwnerID
	w.oldManifest = m
	w.targetID = r.RootID
	w.stateID = r.StateDirID
	w.serviceOwned = true
	return nil
}
func (w *winAdapter) transactionRootsClear() bool {
	entries, e := os.ReadDir(w.program.path)
	if e != nil || len(entries) > 32768 {
		return false
	}
	for _, x := range entries {
		n := strings.ToLower(x.Name())
		if strings.HasPrefix(n, "meshshine-stage-") || strings.HasPrefix(n, "meshshine-backup-") {
			if w.txid == "" || (!strings.EqualFold(x.Name(), filepath.Base(w.stage)) && !strings.EqualFold(x.Name(), filepath.Base(w.backup))) {
				return false
			}
		}
	}
	return true
}
func (w *winAdapter) globalClear() bool {
	official, legacy, policy := officialMarkers()
	return official == absent && legacy == absent && policy && noPendingReboot() && noCompetingTailscaleProcesses() && socketState() == absent && explicitlyElevatedUser() && nativeWindowsSupported() && w.program.still() && w.data.still() && w.mutex != 0 && w.transactionRootsClear()
}
func (w *winAdapter) Preflight(req installplan.Request) (installplan.PackageEvidence, installplan.MachineEvidence, error) {
	w.req = req
	empty := installplan.PackageEvidence{}
	none := installplan.MachineEvidence{}
	if !req.ExplicitConfirm || w.mutex == 0 || w.verifyRelease() != nil {
		return empty, none, ErrDenied
	}
	p, e := namedFolder(windows.FOLDERID_ProgramFiles)
	if e != nil {
		return empty, none, e
	}
	d, e := namedFolder(windows.FOLDERID_ProgramData)
	if e != nil {
		return empty, none, e
	}
	w.program, e = lockParent(p, false)
	if e != nil {
		return empty, none, e
	}
	w.data, e = lockParent(d, true)
	if e != nil {
		return empty, none, e
	}
	w.target = filepath.Join(p, product)
	w.state = filepath.Join(d, "Tailscale")
	if !w.globalClear() {
		return empty, none, ErrDenied
	}
	m := installplan.MachineEvidence{SupportedWindows: true, ElevatedInstallerApproved: true, PolicyVerifiedUnmanaged: true, NoPendingReboot: true, ExclusiveInstallerLock: true, NoCompetingDaemon: true, OfficialProduct: installplan.Absent, LegacyState: installplan.Absent, ProtectedSocket: installplan.Absent}
	if req.Operation == installplan.Install {
		if presenceOf(w.target) != absent || presenceOf(w.state) != absent || fixedServiceState() != absent {
			return empty, none, ErrDenied
		}
		m.Service = installplan.Absent
		m.ProductFiles = installplan.Absent
		m.SharedState = installplan.Absent
		m.Receipt = installplan.Absent
	} else if req.Operation == installplan.Upgrade || req.Operation == installplan.UninstallKeepState {
		// Running owned daemon proof is not available until the independent pipe
		// provider is integrated. Never stop it implicitly; stopped exact ownership only.
		if !req.AllowInterruption || w.readOwned() != nil {
			return empty, none, ErrDenied
		}
		m.Service = installplan.Owned
		m.ProductFiles = installplan.Owned
		m.SharedState = installplan.Owned
		m.Receipt = installplan.Owned
		m.SafeProgramFilesACL = true
		m.SafeStateACL = true
		m.ExactServiceConfig = true
		m.ReceiptVerified = true
		m.ExistingVersion = w.oldReceipt.ProductVersion
		m.ExistingPublisherAnchor = w.oldReceipt.PublisherKeySHA256
		oldDaemon, _ := w.oldManifest.manifest.record(daemonRelative)
		m.ExistingDaemonDigest = oldDaemon.SHA256
		m.ReceiptID = w.oldReceipt.TransactionID
	} else {
		return empty, none, ErrDenied
	}
	return w.verified.packageEvidence(true, true), m, nil
}
func (w *winAdapter) BeginJournal(id string, plan installplan.Plan) error {
	if !validHash(id) || !w.globalClear() || plan.Operation() != w.req.Operation {
		return ErrDenied
	}
	if w.req.Operation == installplan.Install {
		if presenceOf(w.target) != absent || presenceOf(w.state) != absent || fixedServiceState() != absent {
			return ErrDenied
		}
	} else {
		old := w.oldReceipt
		if w.readOwned() != nil || !sameReceipt(old, w.oldReceipt) {
			return ErrDenied
		}
	}
	w.txid = id
	w.stage = filepath.Join(w.program.path, product+"-stage-"+id)
	w.backup = filepath.Join(w.program.path, product+"-backup-"+id)
	if presenceOf(w.stage) != absent || presenceOf(w.backup) != absent {
		return ErrDenied
	}
	var e error
	w.stageID, e = createProtectedDir(w.stage, true)
	if e != nil {
		return e
	}
	w.journalRoot = w.stage
	w.journal, w.journalID, e = newProtectedFile(filepath.Join(w.stage, journalName), true)
	if e != nil {
		return e
	}
	header := journalHeader{1, id, plan.Operation(), "initialized", digest(w.verified.raw)}
	return w.log(header)
}
func (w *winAdapter) log(v any) error {
	if w.journal == nil {
		return ErrDenied
	}
	b, e := json.Marshal(v)
	if e != nil {
		return e
	}
	b = append(b, '\n')
	n, e := w.journal.Write(b)
	if e != nil || n != len(b) || w.journal.Sync() != nil {
		return ErrDenied
	}
	return nil
}
func (w *winAdapter) AppendJournal(step installplan.Step, status string) error {
	return w.log(journalStep{step, status})
}
func (w *winAdapter) journalStill() bool {
	if w.journal == nil {
		return false
	}
	h := windows.Handle(w.journal.Fd())
	id, e := identity(h, filepath.Join(w.journalRoot, journalName), false)
	return e == nil && id == w.journalID && protectedACL(h, false, true)
}
func (w *winAdapter) targetReceipt() Receipt {
	return Receipt{Schema: receiptSchema, Product: product, Status: "complete", TransactionID: w.txid, ReleaseManifestSHA256: digest(w.verified.raw), PublisherKeySHA256: w.verified.keySHA, ProductVersion: w.verified.manifest.Version, RootID: w.targetID, StateDirID: w.stateID, Service: expectedService(w.serviceOwnerID), Files: append([]InstalledFile(nil), w.newFiles...)}
}
func (w *winAdapter) retainedReceipt() Receipt {
	r := w.oldReceipt
	r.Status = "uninstalled-retain-state"
	r.TransactionID = w.txid
	return r
}
func (w *winAdapter) expectedLive() bool {
	if !w.globalClear() || !w.journalStill() {
		return false
	}
	if w.stateID.valid() {
		if !dirMatches(w.state, w.stateID, false) || presenceOf(filepath.Join(w.state, "syspolicy.json")) != absent {
			return false
		}
	} else if presenceOf(w.state) != absent {
		return false
	}
	if w.serviceOwned && !w.serviceRemoved {
		if !exactService(pathFor(w.target, daemonRelative), w.serviceOwnerID) {
			return false
		}
	} else if fixedServiceState() != absent {
		return false
	}
	if w.targetID.valid() {
		if !dirMatches(w.target, w.targetID, true) {
			return false
		}
		if w.targetReady {
			if !payloadExact(w.target, w.newFiles, nil, false) || !manifestExact(w.target, w.verified) || !treeExact(w.target, payloadAllowed(w.newFiles, nil, w.receiptWritten, false)) {
				return false
			}
			if w.receiptWritten {
				r, e := readReceipt(w.target)
				if e != nil || !sameReceipt(r, w.targetReceipt()) {
					return false
				}
			} else if presenceOf(filepath.Join(w.target, receiptName)) != absent {
				return false
			}
		} else {
			if !payloadExact(w.target, w.oldReceipt.Files, w.removed, false) || !manifestExact(w.target, w.oldManifest) || !completedJournalAt(w.target, w.oldReceipt) || !treeExact(w.target, payloadAllowed(w.oldReceipt.Files, w.removed, true, w.retainedWritten)) {
				return false
			}
			r, e := readReceipt(w.target)
			if e != nil {
				return false
			}
			want := w.oldReceipt
			if w.retainedWritten {
				want = w.retainedReceipt()
			}
			if !sameReceipt(r, want) {
				return false
			}
		}
	} else if presenceOf(w.target) != absent {
		return false
	}
	if w.journalRoot == w.stage {
		if !dirMatches(w.stage, w.stageID, true) {
			return false
		}
		if w.stageReady {
			if !payloadExact(w.stage, w.newFiles, nil, false) || !manifestExact(w.stage, w.verified) || !treeExact(w.stage, payloadAllowed(w.newFiles, nil, false, false)) {
				return false
			}
		} else if !treeExact(w.stage, map[string]bool{journalName: true}) {
			return false
		}
	} else if w.journalRoot != w.target || presenceOf(w.stage) != absent {
		return false
	}
	if w.swapped {
		if !dirMatches(w.backup, w.oldReceipt.RootID, true) || !payloadExact(w.backup, w.oldReceipt.Files, nil, false) || !manifestExact(w.backup, w.oldManifest) || !completedJournalAt(w.backup, w.oldReceipt) || !treeExact(w.backup, payloadAllowed(w.oldReceipt.Files, nil, true, false)) {
			return false
		}
	} else if presenceOf(w.backup) != absent {
		return false
	}
	return true
}
func (w *winAdapter) progress() progress {
	return progress{op: w.req.Operation, allowInterruption: w.req.AllowInterruption, stageReady: w.stageReady, stateOwned: w.stateID.valid(), targetReady: w.targetReady, serviceOwned: w.serviceOwned, receiptWritten: w.receiptWritten, swapped: w.swapped, serviceRemoved: w.serviceRemoved, retainedWritten: w.retainedWritten, removed: len(w.removed), oldCount: len(w.oldReceipt.Files)}
}
func (w *winAdapter) VerifyBefore(s installplan.Step) error {
	if !w.expectedLive() || !w.progress().allows(s) {
		return ErrDenied
	}
	return nil
}
func (w *winAdapter) VerifyAfter(s installplan.Step) error {
	if !w.expectedLive() || !w.progress().did(s) {
		return ErrDenied
	}
	return nil
}
func (w *winAdapter) stagePayload() error {
	for _, name := range []string{"Client", "Core"} {
		if _, e := createProtectedDir(filepath.Join(w.stage, name), true); e != nil {
			return e
		}
	}
	records := []InstalledFile{}
	for _, r := range w.verified.manifest.Files {
		if !w.globalClear() {
			return ErrDenied
		}
		src := w.sourceFiles[r.Path]
		if src == nil {
			return ErrDenied
		}
		id, e := copyExact(src, pathFor(w.stage, r.Path), r)
		if e != nil {
			return e
		}
		records = append(records, InstalledFile{r, id})
	}
	if e := writeExact(filepath.Join(w.stage, manifestName), w.verified.raw, true); e != nil {
		return e
	}
	if e := writeExact(filepath.Join(w.stage, signatureName), w.verified.signature, true); e != nil {
		return e
	}
	w.newFiles = records
	w.stageReady = true
	return nil
}
func (w *winAdapter) reopenJournal() error {
	p := filepath.Join(w.journalRoot, journalName)
	if !noReparseExisting(p) {
		return ErrDenied
	}
	u, e := windows.UTF16PtrFromString(p)
	if e != nil {
		return ErrDenied
	}
	h, e := windows.CreateFile(u, windows.GENERIC_READ|windows.GENERIC_WRITE|windows.READ_CONTROL, windows.FILE_SHARE_READ, nil, windows.OPEN_EXISTING, windows.FILE_FLAG_OPEN_REPARSE_POINT, 0)
	if e != nil {
		return ErrDenied
	}
	id, e := identity(h, p, false)
	if e != nil || id != w.journalID || !protectedACL(h, false, true) {
		windows.CloseHandle(h)
		return ErrDenied
	}
	f := os.NewFile(uintptr(h), p)
	if _, e = f.Seek(0, io.SeekEnd); e != nil {
		f.Close()
		return ErrDenied
	}
	w.journal = f
	return nil
}
func (w *winAdapter) moveStageToTarget() error {
	if w.journal == nil || w.journal.Sync() != nil {
		return ErrDenied
	}
	_ = w.journal.Close()
	w.journal = nil
	if e := moveExactDir(w.stage, w.target, w.stageID, true); e != nil {
		return e
	}
	w.journalRoot = w.target
	w.targetID = w.stageID
	w.targetReady = true
	return w.reopenJournal()
}
func (w *winAdapter) removePayload() error {
	for _, r := range w.oldReceipt.Files {
		if !w.globalClear() || fixedServiceState() != absent || !dirMatches(w.target, w.oldReceipt.RootID, true) || !dirMatches(w.state, w.stateID, false) || !payloadExact(w.target, w.oldReceipt.Files, w.removed, false) {
			return ErrDenied
		}
		event := struct {
			Step   installplan.Step `json:"step"`
			File   string           `json:"file"`
			Status string           `json:"status"`
		}{installplan.RemoveOwnedPayload, r.Path, "delete-intent"}
		if w.log(event) != nil {
			return ErrDenied
		}
		if e := deleteOwnedFile(pathFor(w.target, r.Path), r); e != nil {
			return e
		}
		w.removed[r.Path] = true
		event.Status = "deleted-verified"
		if w.log(event) != nil {
			return ErrDenied
		}
	}
	return nil
}
func (w *winAdapter) retainReceipt() error {
	r, e := readReceipt(w.target)
	if e != nil || !sameReceipt(r, w.oldReceipt) {
		return ErrDenied
	}
	from := filepath.Join(w.target, receiptName)
	to := filepath.Join(w.target, retainedReceiptName)
	if presenceOf(to) != absent {
		return ErrDenied
	}
	f, id, e := openFile(from, true, true)
	if e != nil {
		return e
	}
	b, e := readLimited(f, 65536)
	f.Close()
	if e != nil {
		return e
	}
	u, e := windows.UTF16PtrFromString(from)
	if e != nil {
		return e
	}
	v, e := windows.UTF16PtrFromString(to)
	if e != nil {
		return e
	}
	if windows.MoveFileEx(u, v, windows.MOVEFILE_WRITE_THROUGH) != nil {
		return ErrDenied
	}
	m, moved, e := openFile(to, true, true)
	if e != nil {
		return e
	}
	raw, e := readLimited(m, 65536)
	m.Close()
	if e != nil || moved != id || !bytes.Equal(raw, b) || presenceOf(from) != absent {
		return ErrDenied
	}
	next, e := json.Marshal(w.retainedReceipt())
	if e != nil {
		return e
	}
	if e = writeExact(from, next, true); e != nil {
		return e
	}
	w.retainedWritten = true
	return nil
}
func (w *winAdapter) Apply(s installplan.Step) error {
	// Untrusted CLI cannot select a step. The engine calls only an authorized
	// plan and has already flushed the intent and checked fresh ownership.
	switch s {
	case installplan.VerifyAllEvidence, installplan.VerifyOwnedService, installplan.StopOwnedService, installplan.Commit:
		return nil // STOPPED only; no actual StopService request at this stage.
	case installplan.StageProtectedPayload:
		return w.stagePayload()
	case installplan.ProveFreshStatePath:
		id, e := createProtectedDir(w.state, false)
		if e != nil {
			return e
		}
		w.stateID = id
		return nil
	case installplan.VerifyStagedPayload:
		if w.req.Operation == installplan.Install {
			return w.moveStageToTarget()
		}
		return nil
	case installplan.ClaimFixedService:
		if e := createStoppedService(pathFor(w.target, daemonRelative), w.txid); e != nil {
			return e
		}
		w.serviceOwned = true
		w.serviceOwnerID = w.txid
		return nil
	case installplan.SwapOwnedPayload:
		if !exactService(pathFor(w.target, daemonRelative), w.serviceOwnerID) {
			return ErrDenied
		}
		if e := moveExactDir(w.target, w.backup, w.oldReceipt.RootID, true); e != nil {
			return e
		}
		if e := w.moveStageToTarget(); e != nil {
			return e
		}
		w.swapped = true
		return nil // Never auto-restore/start on failure.
	case installplan.WriteInstallationReceipt:
		b, e := json.Marshal(w.targetReceipt())
		if e != nil {
			return e
		}
		if e = writeExact(filepath.Join(w.target, receiptName), b, true); e != nil {
			return e
		}
		w.receiptWritten = true
		return nil
	case installplan.RemoveOwnedService:
		if e := deleteStoppedOwnedService(pathFor(w.target, daemonRelative), w.serviceOwnerID); e != nil {
			return e
		}
		w.serviceRemoved = true
		return nil
	case installplan.RemoveOwnedPayload:
		return w.removePayload()
	case installplan.RetainOwnedStateReceipt:
		return w.retainReceipt()
	default:
		return ErrDenied
	}
}
