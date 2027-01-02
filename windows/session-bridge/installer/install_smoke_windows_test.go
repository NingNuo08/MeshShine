//go:build windows && amd64 && meshshine_install_smoke

// SPDX-License-Identifier: BSD-3-Clause
package installer

// This file is deliberately test-only and requires an isolated hosted
// Windows Server 2025 branch run. It is not a production trust bypass.
// It exercises actual native step/receipt/SCM functions with an inert
// fixture-only signed manifest, NOT the audited network-core package.
import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"debug/pe"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
	"meshshine.local/windows-session/installplan"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"unsafe"
)

const labBranch = "refs/heads/lab/windows-install-smoke-v2-20270102"
const labRepo = "NingNuo08/MeshShine"
const labScope = "isolated-hosted-inert-pe-smoke-only"

type labMarker struct {
	Scope      string `json:"scope"`
	SHA        string `json:"sha"`
	Nonce      string `json:"nonce"`
	FixtureSHA string `json:"fixture_sha256"`
}
type labEvent struct {
	Ref, Before, After string
	Created, Deleted   bool
	Repository         struct {
		FullName string `json:"full_name"`
		Private  bool
	}
}

func labReadBounded(path string, max int64) ([]byte, error) {
	return readFileBounded(path, false, false, max)
}
func labFail(t *testing.T, reason string) {
	t.Helper()
	t.Fatalf("HOLD: %s; no action on unknown or foreign objects", reason)
}

type labCheck struct {
	name string
	ok   bool
}

// Diagnostic names are static literals, never user/environment values.
func labChecks(t *testing.T, checks ...labCheck) {
	t.Helper()
	all := true
	for _, c := range checks {
		t.Logf("guard %s=%t", c.name, c.ok)
		all = all && c.ok
	}
	if !all {
		labFail(t, "one or more fixed lab guard checks failed")
	}
}
func labEnvironment(t *testing.T) string {
	t.Helper()
	labChecks(t,
		labCheck{"production_disabled", !productionReleaseEnabled && releasePublicKeyHex == ""},
		labCheck{"github_actions", os.Getenv("GITHUB_ACTIONS") == "true"},
		labCheck{"ci", os.Getenv("CI") == "true"},
		labCheck{"github_hosted", os.Getenv("RUNNER_ENVIRONMENT") == "github-hosted"},
		labCheck{"windows", os.Getenv("RUNNER_OS") == "Windows"},
		labCheck{"x64", os.Getenv("RUNNER_ARCH") == "X64"},
		labCheck{"image_os", os.Getenv("ImageOS") == "win25-vs2026"},
		labCheck{"repository", os.Getenv("GITHUB_REPOSITORY") == labRepo},
		labCheck{"branch", os.Getenv("GITHUB_REF") == labBranch},
		labCheck{"event_name", os.Getenv("GITHUB_EVENT_NAME") == "push"},
		labCheck{"first_attempt", os.Getenv("GITHUB_RUN_ATTEMPT") == "1"},
		labCheck{"job", os.Getenv("GITHUB_JOB") == "install-smoke"},
		labCheck{"lab_scope", os.Getenv("MESHSHINE_INSTALL_SMOKE") == labScope},
	)
	// Independent OS evidence prevents accidental execution on a Windows 11 PC.
	v := windows.RtlGetVersion()
	labChecks(t,
		labCheck{"os_metadata", v != nil},
		labCheck{"server_product_type", v != nil && v.ProductType == 3},
		labCheck{"os_major", v != nil && v.MajorVersion == 10},
		labCheck{"server_build", v != nil && v.BuildNumber == 26100},
		labCheck{"native_windows_supported", nativeWindowsSupported()},
		labCheck{"explicit_elevated_user", explicitlyElevatedUser()},
	)
	workspace := filepath.Clean(os.Getenv("GITHUB_WORKSPACE"))
	cwd, e := os.Getwd()
	labChecks(t,
		labCheck{"cwd_available", e == nil},
		labCheck{"workspace_local", localPath(workspace)},
		labCheck{"workspace_no_reparse", noReparseExisting(workspace)},
		labCheck{"checkout_package", e == nil && strings.EqualFold(cwd, filepath.Join(workspace, "windows", "session-bridge", "installer"))},
	)
	raw, e := labReadBounded(filepath.Clean(os.Getenv("GITHUB_EVENT_PATH")), 1<<20)
	var event labEvent
	parsed := e == nil && json.Unmarshal(raw, &event) == nil
	labChecks(t,
		labCheck{"event_readable", e == nil},
		labCheck{"event_parsed", parsed},
		labCheck{"event_branch", parsed && event.Ref == labBranch},
		labCheck{"created", parsed && event.Created},
		labCheck{"not_deleted", parsed && !event.Deleted},
		labCheck{"initial_before", parsed && event.Before == strings.Repeat("0", 40)},
		labCheck{"after_matches_sha", parsed && len(event.After) == 40 && event.After == os.Getenv("GITHUB_SHA")},
		labCheck{"event_repository", parsed && event.Repository.FullName == labRepo},
		labCheck{"public_repository", parsed && !event.Repository.Private},
	)
	root := filepath.Join(filepath.Clean(os.Getenv("RUNNER_TEMP")), "meshshine-install-smoke-v2-20270102")
	labChecks(t,
		labCheck{"lab_root_local", localPath(root)},
		labCheck{"lab_parent_no_reparse", noReparseExisting(filepath.Dir(root))},
	)
	return root
}
func labGuard(t *testing.T) (string, labMarker) {
	t.Helper()
	var no labMarker
	root := labEnvironment(t)
	if !noReparseExisting(root) {
		labFail(t, "hosted lab directory unknown")
	}
	b, e := labReadBounded(filepath.Join(root, "lab-marker.json"), 4096)
	if e != nil || json.Unmarshal(bytes.TrimPrefix(b, []byte{0xef, 0xbb, 0xbf}), &no) != nil ||
		no.Scope != labScope || no.SHA != os.Getenv("GITHUB_SHA") || !validHash(no.Nonce) || no.Nonce != os.Getenv("MESHSHINE_LAB_NONCE") || !validHash(no.FixtureSHA) {
		labFail(t, "one-use marker not exact")
	}
	return root, no
}

// Fixed adapter/driver registry markers plus workflow's read-only inventory.
// No adapter/driver API is used to change state or load a DLL.
func labNoDriver() bool {
	return mergePresence(
		regState(registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Services\Wintun`, registry.WOW64_64KEY),
		regState(registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Control\Network\{4D36E972-E325-11CE-BFC1-08002BE10318}\{37217669-42da-4657-a55b-0d995d328250}`, registry.WOW64_64KEY),
		regState(registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Services\Tcpip\Parameters\Interfaces\{37217669-42da-4657-a55b-0d995d328250}`, registry.WOW64_64KEY),
	) == absent
}
func labAdapter(t *testing.T, op installplan.Operation, pub ed25519.PublicKey, m VerifiedManifest) *winAdapter {
	t.Helper()
	w := newWinAdapter(pub)
	w.req = installplan.Request{Operation: op, ExplicitConfirm: true, AllowInterruption: op == installplan.UninstallKeepState}
	w.verified = m
	// Deliberately do NOT call/enable production Acquire/Preflight/Run.
	// Native transaction primitives still recheck their unmodified globalClear.
	sd, e := windows.SecurityDescriptorFromString("O:BAG:BAD:P(A;;GA;;;SY)(A;;GA;;;BA)")
	if e != nil {
		labFail(t, "mutex ACL")
	}
	sa := windows.SecurityAttributes{Length: uint32(unsafe.Sizeof(windows.SecurityAttributes{})), SecurityDescriptor: sd}
	name, _ := windows.UTF16PtrFromString(`Global\MeshShine.StandaloneSetup.v1`)
	h, e := windows.CreateMutex(&sa, true, name)
	runtime.KeepAlive(sd)
	if e != nil || h == 0 {
		if h != 0 {
			windows.CloseHandle(h)
		}
		labFail(t, "exclusive mutex unavailable")
	}
	w.mutex = h
	t.Cleanup(w.Release)
	p, e := namedFolder(windows.FOLDERID_ProgramFiles)
	if e != nil {
		labFail(t, "ProgramFiles unknown")
	}
	d, e := namedFolder(windows.FOLDERID_ProgramData)
	if e != nil {
		labFail(t, "ProgramData unknown")
	}
	w.program, e = lockParent(p, false)
	if e != nil {
		labFail(t, "ProgramFiles parent ACL not proven")
	}
	w.data, e = lockParent(d, true)
	if e != nil {
		labFail(t, "ProgramData parent ACL not proven")
	}
	w.target = filepath.Join(p, product)
	w.state = filepath.Join(d, "Tailscale")
	if !w.globalClear() || !labNoDriver() {
		labFail(t, "unmodified native host gate or driver marker not clear")
	}
	return w
}
func labRelease(w *winAdapter) {
	w.Release()
	// Prevent t.Cleanup from double-closing already released handles.
	w.sourceFiles = nil
	w.selfFile = nil
	w.journal = nil
	w.program.h = 0
	w.data.h = 0
	w.mutex = 0
}
func labJournal(t *testing.T, w *winAdapter) {
	t.Helper()
	if !w.globalClear() || !labNoDriver() {
		labFail(t, "fresh native host proof lost")
	}
	var nonce [32]byte
	if _, e := rand.Read(nonce[:]); e != nil {
		labFail(t, "nonce unavailable")
	}
	w.txid = hex.EncodeToString(nonce[:])
	w.stage = filepath.Join(w.program.path, product+"-stage-"+w.txid)
	w.backup = filepath.Join(w.program.path, product+"-backup-"+w.txid)
	if presenceOf(w.stage) != absent || presenceOf(w.backup) != absent {
		labFail(t, "stage collision")
	}
	var e error
	w.stageID, e = createProtectedDir(w.stage, true)
	if e != nil {
		labFail(t, "protected stage create")
	}
	w.journalRoot = w.stage
	w.journal, w.journalID, e = newProtectedFile(filepath.Join(w.stage, journalName), true)
	if e != nil || w.log(journalHeader{1, w.txid, w.req.Operation, "initialized", digest(w.verified.raw)}) != nil {
		labFail(t, "durable journal initialize")
	}
}
func labSteps(t *testing.T, w *winAdapter, steps []installplan.Step) {
	t.Helper()
	for _, s := range steps {
		if !labNoDriver() || w.VerifyBefore(s) != nil {
			labFail(t, "native before "+fmt.Sprintf("%d", s))
		}
		if w.AppendJournal(s, "intent") != nil || w.Apply(s) != nil {
			labFail(t, "native apply "+fmt.Sprintf("%d", s))
		}
		if !labNoDriver() || w.VerifyAfter(s) != nil || w.AppendJournal(s, "verified") != nil {
			labFail(t, "native after "+fmt.Sprintf("%d", s))
		}
		t.Logf("native step %d: verified", s)
	}
}
func labCleanHost(t *testing.T) {
	t.Helper()
	installed, legacy, policy := officialMarkers()
	labChecks(t,
		labCheck{"official_absent", installed == absent},
		labCheck{"legacy_absent", legacy == absent},
		labCheck{"unmanaged", policy},
		labCheck{"reboot_clear", noPendingReboot()},
		labCheck{"process_clear", noCompetingTailscaleProcesses()},
		labCheck{"pipe_absent", socketState() == absent},
		labCheck{"service_absent", fixedServiceState() == absent},
		labCheck{"driver_clear", labNoDriver()},
	)
	pf, epf := namedFolder(windows.FOLDERID_ProgramFiles)
	pd, epd := namedFolder(windows.FOLDERID_ProgramData)
	labChecks(t,
		labCheck{"program_files_known", epf == nil},
		labCheck{"program_data_known", epd == nil},
	)
	labChecks(t,
		labCheck{"product_absent", presenceOf(filepath.Join(pf, product)) == absent},
		labCheck{"state_absent", presenceOf(filepath.Join(pd, "Tailscale")) == absent},
	)
	// Validate the same actual parent security checks before creating the
	// runner-only signer or any installation objects.
	p, ep := lockParent(pf, false)
	if ep == nil {
		defer windows.CloseHandle(p.h)
	}
	d, ed := lockParent(pd, true)
	if ed == nil {
		defer windows.CloseHandle(d.h)
	}
	labChecks(t,
		labCheck{"program_files_parent_acl", ep == nil},
		labCheck{"program_data_parent_acl", ed == nil},
	)
	labChecks(t,
		labCheck{"program_files_parent_identity", p.still()},
		labCheck{"program_data_parent_identity", d.still()},
	)
}
func TestHostedRunnerCleanPreflight(t *testing.T) {
	root := labEnvironment(t)
	if presenceOf(root) != absent {
		labFail(t, "lab root already exists")
	}
	labCleanHost(t)
	t.Log("read-only preflight passed before temporary signing or native writes")
}
func TestHostedRunnerStoppedInstallSmoke(t *testing.T) {
	root, marker := labGuard(t)
	labCleanHost(t)
	fixture := filepath.Join(root, "fixture.exe")
	pef, e := pe.Open(fixture)
	if e != nil {
		labFail(t, "fixture PE not readable")
	}
	native := pef.Machine == pe.IMAGE_FILE_MACHINE_AMD64
	_ = pef.Close()
	if !native {
		labFail(t, "fixture not amd64")
	}
	f, _, e := openFile(fixture, false, false)
	if e != nil {
		labFail(t, "fixture not stable")
	}
	t.Cleanup(func() { f.Close() })
	st, e := f.Stat()
	if e != nil || st.Size() <= 0 || st.Size() > 20<<20 {
		labFail(t, "fixture size")
	}
	rec := FileRecord{Path: daemonRelative, Bytes: st.Size(), SHA256: marker.FixtureSHA}
	if !verifySignedFile(f, fixture, rec) {
		labFail(t, "fixture hash or temporary Authenticode trust not verified")
	}
	pub, priv, e := ed25519.GenerateKey(rand.Reader)
	if e != nil {
		labFail(t, "lab key generation")
	}
	// Explicitly a different lab-only schema, not an upstream core/driver claim.
	labRaw, _ := json.Marshal(struct {
		Scope, SHA string
		Bytes      int64
	}{labScope, rec.SHA256, rec.Bytes})
	sig := ed25519.Sign(priv, labRaw)
	clear(priv)
	if !ed25519.Verify(pub, labRaw, sig) {
		labFail(t, "lab signature")
	}
	if _, e := verifyManifest(labRaw, sig, pub); e == nil {
		labFail(t, "production accepted lab fixture")
	}
	m := VerifiedManifest{manifest: ReleaseManifest{Version: installplan.Version{Patch: 1}, Files: []FileRecord{rec}}, raw: labRaw, signature: sig, keySHA: digest(pub)}
	w := labAdapter(t, installplan.Install, pub, m)
	if presenceOf(w.target) != absent || presenceOf(w.state) != absent || fixedServiceState() != absent {
		labFail(t, "fresh ownership absence lost")
	}
	w.sourceFiles[rec.Path] = f
	t.Log("fixture signed/authenticated; production manifest rejects lab schema; no core or driver payload")
	labJournal(t, w)
	labSteps(t, w, []installplan.Step{installplan.VerifyAllEvidence, installplan.StageProtectedPayload, installplan.ProveFreshStatePath, installplan.VerifyStagedPayload, installplan.ClaimFixedService, installplan.WriteInstallationReceipt, installplan.Commit})
	installedReceipt, e := readReceipt(w.target)
	if e != nil || !receiptMatches(installedReceipt, m) || !completedJournalAt(w.target, installedReceipt) ||
		!exactService(pathFor(w.target, daemonRelative), installedReceipt.Service.OwnerID) ||
		!payloadExact(w.target, installedReceipt.Files, nil, true) || !treeExact(w.target, payloadAllowed(installedReceipt.Files, nil, true, false)) ||
		!dirMatches(w.state, installedReceipt.StateDirID, false) {
		labFail(t, "installed owned stopped receipt/ACL/hash")
	}
	if createStoppedService(pathFor(w.target, daemonRelative), strings.Repeat("a", 64)) == nil ||
		!exactService(pathFor(w.target, daemonRelative), installedReceipt.Service.OwnerID) {
		labFail(t, "duplicate service rejected/unchanged")
	}
	if deleteStoppedOwnedService(pathFor(w.target, daemonRelative), strings.Repeat("b", 64)) == nil ||
		!exactService(pathFor(w.target, daemonRelative), installedReceipt.Service.OwnerID) {
		labFail(t, "foreign receipt deletion rejected/unchanged")
	}
	t.Log("installed inert service demand STOPPED, exact protected receipt and file ID; duplicate and foreign removal denied")
	labRelease(w)
	// Exact explicit owned stopped uninstall only. This test-only lab schema
	// is independently reverified; production verifyManifest remains false.
	u := labAdapter(t, installplan.UninstallKeepState, pub, m)
	raw, e := readFileBounded(filepath.Join(u.target, manifestName), true, true, 65536)
	if e != nil || !bytes.Equal(raw, labRaw) {
		labFail(t, "lab installed manifest mismatch")
	}
	signed, e := readFileBounded(filepath.Join(u.target, signatureName), true, true, 64)
	if e != nil || !bytes.Equal(signed, sig) || !ed25519.Verify(pub, raw, signed) {
		labFail(t, "lab installed signature mismatch")
	}
	r, e := readReceipt(u.target)
	if e != nil || !sameReceipt(r, installedReceipt) || !receiptMatches(r, m) || !completedJournalAt(u.target, r) ||
		!dirMatches(u.target, r.RootID, true) || !dirMatches(u.state, r.StateDirID, false) || presenceOf(filepath.Join(u.state, "syspolicy.json")) != absent ||
		!payloadExact(u.target, r.Files, nil, true) || !treeExact(u.target, payloadAllowed(r.Files, nil, true, false)) ||
		!exactService(pathFor(u.target, daemonRelative), r.Service.OwnerID) {
		labFail(t, "uninstall exact positive ownership proof")
	}
	u.oldReceipt = r
	u.oldManifest = m
	u.targetID = r.RootID
	u.stateID = r.StateDirID
	u.serviceOwnerID = r.Service.OwnerID
	u.serviceOwned = true
	labJournal(t, u)
	labSteps(t, u, []installplan.Step{installplan.VerifyAllEvidence, installplan.VerifyOwnedService, installplan.StopOwnedService, installplan.RemoveOwnedService, installplan.RemoveOwnedPayload, installplan.RetainOwnedStateReceipt, installplan.Commit})
	final, e := readReceipt(u.target)
	if e != nil || !sameReceipt(final, u.retainedReceipt()) || fixedServiceState() != absent ||
		presenceOf(pathFor(u.target, daemonRelative)) != absent || !dirMatches(u.state, r.StateDirID, false) ||
		!noCompetingTailscaleProcesses() || socketState() != absent || !labNoDriver() {
		labFail(t, "uninstall stopped service absent/state retained")
	}
	t.Log("uninstall exact owned service absent; inert payload absent; protected state/evidence retained; no driver/daemon execution")
}
