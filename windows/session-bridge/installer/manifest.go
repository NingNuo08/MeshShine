// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"bytes"
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"sort"
	"strings"

	"meshshine.local/windows-session/installplan"
)

const (
	product           = "MeshShine"
	releaseSchema     = 1
	receiptSchema     = 1
	manifestName      = "release-manifest.json"
	signatureName     = "release-manifest.sig"
	receiptName       = "install-receipt.json"
	daemonRelative    = "Core/tailscaled.exe"
	fixedUnsignedCore = "12e6cddb579d772c9bf140ed8584ac1d13c0dca8cdbfa46dcfc835fd40d568e2"
	serviceDisplay    = "MeshShine (Tailscale network engine)"
)

var ErrDenied = errors.New("installation evidence incomplete or invalid")
var requiredPaths = []string{"Client/LICENSE", "Client/MeshShine.Session.exe", "Client/MeshShine.Windows.exe", "Client/THIRD-PARTY-NOTICES.txt", "Core/BUILD-PROVENANCE.json", "Core/CORE-DEPENDENCIES.json", "Core/CORE-NOTICES.txt", "Core/WINTUN-LICENSE.txt", "Core/tailscaled.exe", "Core/wintun.dll"}

func digest(b []byte) string { s := sha256.Sum256(b); return hex.EncodeToString(s[:]) }
func validHash(s string) bool {
	if len(s) != 64 || s == strings.Repeat("0", 64) {
		return false
	}
	for _, x := range s {
		if !(x >= '0' && x <= '9' || x >= 'a' && x <= 'f') {
			return false
		}
	}
	return true
}
func validVersion(v installplan.Version) bool {
	return v != (installplan.Version{}) && v.Major <= 65535 && v.Minor <= 65535 && v.Patch <= 65535
}
func canonicalDecode(raw []byte, max int, v any) bool {
	if len(raw) == 0 || len(raw) > max {
		return false
	}
	d := json.NewDecoder(bytes.NewReader(raw))
	d.DisallowUnknownFields()
	if d.Decode(v) != nil {
		return false
	}
	normalized, e := json.Marshal(v)
	return e == nil && bytes.Equal(raw, normalized) // rejects duplicates, whitespace, alternate encodings and trailing bytes
}

type FileRecord struct {
	Path   string `json:"path"`
	Bytes  int64  `json:"bytes"`
	SHA256 string `json:"sha256"`
}
type ReleaseManifest struct {
	Schema             int                 `json:"schema"`
	Product            string              `json:"product"`
	Version            installplan.Version `json:"product_version"`
	CoreVersion        string              `json:"core_version"`
	Architecture       string              `json:"architecture"`
	SourceCommit       string              `json:"source_commit"`
	ModuleSum          string              `json:"module_sum"`
	ModSum             string              `json:"mod_sum"`
	Toolchain          string              `json:"toolchain"`
	BuildTags          string              `json:"build_tags"`
	UnsignedCoreSHA256 string              `json:"unsigned_core_sha256"`
	InstallerSHA256    string              `json:"installer_sha256"`
	WintunVersion      string              `json:"wintun_version"`
	WintunZIP          string              `json:"wintun_zip_sha256"`
	FrontendCompatible bool                `json:"frontend_compatible"`
	Files              []FileRecord        `json:"files"`
}

func (m ReleaseManifest) record(path string) (FileRecord, bool) {
	for _, x := range m.Files {
		if x.Path == path {
			return x, true
		}
	}
	return FileRecord{}, false
}
func (m ReleaseManifest) valid() bool {
	if m.Schema != releaseSchema || m.Product != product || !validVersion(m.Version) || m.CoreVersion != installplan.ReviewedCoreVersion || m.Architecture != "amd64" || m.SourceCommit != installplan.UpstreamCommit || m.ModuleSum != installplan.UpstreamModuleSum || m.ModSum != installplan.UpstreamModSum || m.Toolchain != installplan.ToolchainVersion || m.BuildTags != installplan.ApprovedBuildTags || m.UnsignedCoreSHA256 != fixedUnsignedCore || !validHash(m.InstallerSHA256) || m.WintunVersion != installplan.WintunVersion || m.WintunZIP != installplan.WintunZIPDigest || !m.FrontendCompatible || len(m.Files) != len(requiredPaths) {
		return false
	}
	for i, f := range m.Files {
		if f.Path != requiredPaths[i] || f.Bytes <= 0 || f.Bytes > 200<<20 || !validHash(f.SHA256) {
			return false
		}
	}
	dll, _ := m.record("Core/wintun.dll")
	license, _ := m.record("Core/WINTUN-LICENSE.txt")
	return dll.SHA256 == installplan.WintunAMD64Digest && dll.Bytes == 427552 && license.SHA256 == installplan.WintunLicenseDigest && license.Bytes == 5431
}

// Only a fixed release public key establishes the independent trust chain.
// No manifest-supplied key or test key is accepted by the production entry.
type VerifiedManifest struct {
	manifest       ReleaseManifest
	raw, signature []byte
	keySHA         string
}

func verifyManifest(raw, sig []byte, key ed25519.PublicKey) (VerifiedManifest, error) {
	var m ReleaseManifest
	if len(key) != ed25519.PublicKeySize || len(sig) != ed25519.SignatureSize || !canonicalDecode(raw, 65536, &m) || !m.valid() || !ed25519.Verify(key, raw, sig) {
		return VerifiedManifest{}, ErrDenied
	}
	return VerifiedManifest{m, bytes.Clone(raw), bytes.Clone(sig), digest(key)}, nil
}
func (m VerifiedManifest) packageEvidence(payloadVerified, originalDriverSigned bool) installplan.PackageEvidence {
	d, _ := m.manifest.record(daemonRelative)
	ui, _ := m.manifest.record("Client/MeshShine.Windows.exe")
	bridge, _ := m.manifest.record("Client/MeshShine.Session.exe")
	dll, _ := m.manifest.record("Core/wintun.dll")
	license, _ := m.manifest.record("Core/WINTUN-LICENSE.txt")
	x := m.manifest
	return installplan.PackageEvidence{ProductVersion: x.Version, CoreVersion: x.CoreVersion, Architecture: x.Architecture, OwnPublisherAnchor: m.keySHA, ManifestSigner: m.keySHA, DaemonDigest: d.SHA256, UIDigest: ui.SHA256, BridgeDigest: bridge.SHA256, WintunDigest: dll.SHA256, DriverLicenseDigest: license.SHA256, WintunZIP: x.WintunZIP, WintunVersion: x.WintunVersion, SourceCommit: x.SourceCommit, ModuleSum: x.ModuleSum, ModSum: x.ModSum, Toolchain: x.Toolchain, BuildTag: x.BuildTags, ManifestTrust: m.manifest.valid() && validHash(m.keySHA), PayloadTrust: payloadVerified, DriverOriginalSignature: originalDriverSigned, DriverLicenseIncluded: payloadVerified, UpstreamUnchanged: m.manifest.valid(), DependencyLockVerified: m.manifest.valid(), OfficialUpdaterOmitted: m.manifest.valid(), LocalWebClientOmitted: m.manifest.valid()}
}

// Receipt is ownership evidence only when accompanied by the independently
// authenticated installed manifest, protected ACL and live exact file IDs/hash.
// No identity, access token, account, node, IP or state data is recorded.
type Identity struct {
	VolumeSerial uint32 `json:"volume_serial"`
	FileIndex    uint64 `json:"file_index"`
}

func (i Identity) valid() bool { return i.VolumeSerial != 0 && i.FileIndex != 0 }

type InstalledFile struct {
	FileRecord
	Identity Identity `json:"identity"`
}
type ServiceRecord struct {
	Name          string   `json:"name"`
	Account       string   `json:"account"`
	Start         string   `json:"start"`
	RelativeImage string   `json:"relative_image"`
	Dependencies  []string `json:"dependencies"`
	OwnerID       string   `json:"owner_id"`
}

var dependencies = []string{"Dnscache", "iphlpsvc", "netprofm", "WinHttpAutoProxySvc"}

func expectedService(owner string) ServiceRecord {
	return ServiceRecord{installplan.ServiceName, "LocalSystem", "demand", daemonRelative, append([]string(nil), dependencies...), owner}
}
func serviceRecordEqual(a, b ServiceRecord) bool {
	if a.Name != b.Name || a.Account != b.Account || a.Start != b.Start || a.RelativeImage != b.RelativeImage || a.OwnerID != b.OwnerID || !validHash(a.OwnerID) || len(a.Dependencies) != len(b.Dependencies) {
		return false
	}
	x := append([]string(nil), a.Dependencies...)
	y := append([]string(nil), b.Dependencies...)
	sort.Strings(x)
	sort.Strings(y)
	for i := range x {
		if x[i] != y[i] {
			return false
		}
	}
	return true
}

type Receipt struct {
	Schema                int                 `json:"schema"`
	Product               string              `json:"product"`
	Status                string              `json:"status"`
	TransactionID         string              `json:"transaction_id"`
	ReleaseManifestSHA256 string              `json:"release_manifest_sha256"`
	PublisherKeySHA256    string              `json:"publisher_key_sha256"`
	ProductVersion        installplan.Version `json:"product_version"`
	RootID                Identity            `json:"root_id"`
	StateDirID            Identity            `json:"state_dir_id"`
	Service               ServiceRecord       `json:"service"`
	Files                 []InstalledFile     `json:"files"`
}

func receiptMatches(r Receipt, m VerifiedManifest) bool {
	if r.Schema != receiptSchema || r.Product != product || r.Status != "complete" || !validHash(r.TransactionID) || r.ReleaseManifestSHA256 != digest(m.raw) || r.PublisherKeySHA256 != m.keySHA || r.ProductVersion != m.manifest.Version || !r.RootID.valid() || !r.StateDirID.valid() || r.RootID == r.StateDirID || !serviceRecordEqual(r.Service, expectedService(r.Service.OwnerID)) || len(r.Files) != len(m.manifest.Files) {
		return false
	}
	ids := map[Identity]bool{}
	for i, f := range r.Files {
		if f.FileRecord != m.manifest.Files[i] || !f.Identity.valid() || ids[f.Identity] || f.Identity == r.RootID || f.Identity == r.StateDirID {
			return false
		}
		ids[f.Identity] = true
	}
	return true
}
