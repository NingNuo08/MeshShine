// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"os"
	"path/filepath"
	"testing"
)

func TestDryRunNeverAuthorizesInstall(t *testing.T) {
	for _, ev := range []Truth{Absent, Present, Unknown, ""} {
		e := Evidence{ev, ev, ev, ev, ev, ev, ev, ev, ev}
		for _, valid := range []bool{false, true} {
			r := disposition(valid, e)
			if r.InstallAuthorized || r.TrustedRelease || r.Result == "" {
				t.Fatal("untrusted install authorized")
			}
		}
	}
}
func TestUnknownNeverAbsent(t *testing.T) {
	if merge(Absent, Unknown) != Unknown || merge(Unknown, Present) != Present || merge(Absent, Absent) != Absent {
		t.Fatal("unsafe evidence fold")
	}
}
func TestAllOtherArgsNeverReadMetadata(t *testing.T) {
	for _, args := range [][]string{nil, {"--install"}, {"--upgrade"}, {"--uninstall"}, {"--dry-run", "--install"}, {"--dry-run", "--force"}} {
		var buf bytes.Buffer
		calls := 0
		scan := func() Evidence { calls++; return unknownEvidence() }
		if execute(args, "", scan, nil, &buf) == 0 || calls != 0 {
			t.Fatal("unexpected operation")
		}
	}
}
func TestActualPayloadIntegrityAndTamper(t *testing.T) {
	root := t.TempDir()
	data := []byte("synthetic")
	sum := sha256.Sum256(data)
	p := filepath.Join(root, "test.exe")
	if err := os.WriteFile(p, data, 0600); err != nil {
		t.Fatal(err)
	}
	item := FileRecord{"test.exe", int64(len(data)), hex.EncodeToString(sum[:])}
	if !verifyPayload(root, []FileRecord{item}) {
		t.Fatal("valid fixture denied")
	}
	for _, bad := range []FileRecord{{"../test.exe", item.Bytes, item.SHA256}, {"/test.exe", item.Bytes, item.SHA256}, {"C:/test.exe", item.Bytes, item.SHA256}, {"test.exe", item.Bytes + 1, item.SHA256}, {"test.exe", item.Bytes, ""}} {
		if verifyPayload(root, []FileRecord{bad}) {
			t.Fatal("unsafe or changed record accepted")
		}
	}
	if verifyPayload(root, []FileRecord{item, item}) {
		t.Fatal("duplicate record accepted")
	}
	if err := os.WriteFile(p, []byte("tampered!"), 0600); err != nil {
		t.Fatal(err)
	}
	if verifyPayload(root, []FileRecord{item}) {
		t.Fatal("tamper accepted")
	}
}
func TestDryRunOnlyOutputsBlocked(t *testing.T) {
	buf := bytes.Buffer{}
	calls := 0
	code := execute([]string{"--dry-run"}, t.TempDir(), func() Evidence { calls++; return unknownEvidence() }, nil, &buf)
	if code == 0 || calls != 1 || !bytes.Contains(buf.Bytes(), []byte(`"install_authorized":false`)) {
		t.Fatal("unexpected dry-run")
	}
}

// In the final bundle audit this uses the exact staged payload, not a mock.
func TestCompiledPayloadManifestOnActualBundle(t *testing.T) {
	root := os.Getenv("MESHSHINE_PREVIEW_TEST_ROOT")
	if root == "" {
		t.Skip("exact bundle not supplied")
	}
	if len(payloadRecords) != 12 || !verifyPayload(root, payloadRecords) {
		t.Fatal("compiled payload not exact")
	}
}
