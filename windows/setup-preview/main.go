// SPDX-License-Identifier: BSD-3-Clause
// MeshShine dry-run bootstrap research. No installer/SCM write code compiled.
package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
)

type Truth string

const (
	Absent  Truth = "absent"
	Present Truth = "present"
	Unknown Truth = "unknown"
)

type Evidence struct {
	Service           Truth `json:"fixed_service"`
	OfficialFiles     Truth `json:"official_program_files"`
	SharedState       Truth `json:"shared_state_directory"`
	CurrentUserLegacy Truth `json:"current_user_legacy_directory"`
	OtherUsersLegacy  Truth `json:"all_other_user_legacy_state"`
	TargetFiles       Truth `json:"meshshine_target_directory"`
	OfficialRegistry  Truth `json:"known_official_registry_markers"`
	PolicyMarkers     Truth `json:"known_policy_markers"`
	ProtectedPipe     Truth `json:"protected_pipe_listener"`
}

func unknownEvidence() Evidence {
	return Evidence{Unknown, Unknown, Unknown, Unknown, Unknown, Unknown, Unknown, Unknown, Unknown}
}
func merge(xs ...Truth) Truth {
	for _, x := range xs {
		if x == Present {
			return Present
		}
	}
	for _, x := range xs {
		if x != Absent {
			return Unknown
		}
	}
	return Absent
}
func (e Evidence) all() []Truth {
	return []Truth{e.Service, e.OfficialFiles, e.SharedState, e.CurrentUserLegacy, e.OtherUsersLegacy, e.TargetFiles, e.OfficialRegistry, e.PolicyMarkers, e.ProtectedPipe}
}

type FileRecord struct {
	Path   string `json:"path"`
	Bytes  int64  `json:"bytes"`
	SHA256 string `json:"sha256"`
}

func verifyPayload(root string, records []FileRecord) bool {
	if len(records) == 0 || len(records) > 64 || !filepath.IsAbs(root) {
		return false
	}
	seen := map[string]bool{}
	for _, r := range records {
		// Paths are compiled into the dry-run executable, not accepted from args or an untrusted manifest.
		if r.Path == "" || r.Bytes <= 0 || r.Bytes > 200<<20 || len(r.SHA256) != 64 || strings.ContainsAny(r.Path, ":\\") || strings.HasPrefix(r.Path, "/") || strings.Contains(r.Path, "..") {
			return false
		}
		if filepath.ToSlash(filepath.Clean(filepath.FromSlash(r.Path))) != r.Path || seen[strings.ToLower(r.Path)] {
			return false
		}
		seen[strings.ToLower(r.Path)] = true
		p := filepath.Join(root, filepath.FromSlash(r.Path))
		if !safeLocalPath(p) {
			return false
		}
		info, err := os.Lstat(p)
		if err != nil || !info.Mode().IsRegular() || info.Size() != r.Bytes {
			return false
		}
		f, err := os.Open(p)
		if err != nil {
			return false
		}
		h := sha256.New()
		n, err := io.Copy(h, io.LimitReader(f, r.Bytes+1))
		f.Close()
		if err != nil || n != r.Bytes || hex.EncodeToString(h.Sum(nil)) != r.SHA256 {
			return false
		}
	}
	return true
}

type Report struct {
	Mode              string   `json:"mode"`
	PayloadIntegrity  bool     `json:"payload_integrity"`
	TrustedRelease    bool     `json:"trusted_release"`
	InstallAuthorized bool     `json:"install_authorized"`
	Result            string   `json:"result"`
	Evidence          Evidence `json:"metadata"`
}

func disposition(payload bool, e Evidence) Report {
	r := Report{Mode: "explicit-dry-run-only", PayloadIntegrity: payload, TrustedRelease: false, InstallAuthorized: false, Evidence: e, Result: "blocked: unsigned experiment; no installer implementation"}
	if !payload {
		r.Result = "blocked: payload integrity mismatch or unknown"
		return r
	}
	for _, x := range e.all() {
		if x == Present {
			r.Result = "blocked: existing installation/state/policy evidence; do not touch it"
			return r
		}
	}
	for _, x := range e.all() {
		if x != Absent {
			r.Result = "blocked: incomplete machine evidence; unsigned experiment"
			return r
		}
	}
	return r
}
func execute(args []string, root string, scan func() Evidence, records []FileRecord, out io.Writer) int {
	if len(args) != 1 || args[0] != "--dry-run" {
		fmt.Fprintln(out, "MeshShine standalone research: no installation code. Explicit --dry-run performs read-only metadata checks. Install/upgrade/uninstall are unavailable.")
		return 3
	}
	e := scan()
	r := disposition(verifyPayload(root, records), e)
	_ = json.NewEncoder(out).Encode(r)
	// Never reports success/authorization to install; script automation must not treat this as a setup tool.
	return 3
}
func main() {
	exe, err := os.Executable()
	if err != nil {
		fmt.Println("blocked: executable location unavailable")
		os.Exit(3)
	}
	os.Exit(execute(os.Args[1:], filepath.Dir(exe), hostEvidence, payloadRecords, os.Stdout))
}
func pathPresence(p string) Truth {
	if p == "" {
		return Unknown
	}
	_, err := os.Lstat(p)
	switch {
	case err == nil:
		return Present
	case errors.Is(err, os.ErrNotExist):
		return Absent
	default:
		return Unknown
	}
}
