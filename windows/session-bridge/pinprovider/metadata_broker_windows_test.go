// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"golang.org/x/sys/windows"
	"strings"
	"testing"
	"unsafe"
)

func TestNativeMetadataBrokerHeldBeforeOSAccess(t *testing.T) {
	if ServeOwnedMetadataBroker(t.Context(), strings.Repeat("a", 64)) == nil {
		t.Fatal("unsigned experiment must not open broker")
	}
}
func TestBrokerTokenStatsNativeABI(t *testing.T) {
	var s brokerTokenStats
	if unsafe.Sizeof(s) != 56 || unsafe.Offsetof(s.TokenID) != 0 || unsafe.Offsetof(s.AuthenticationID) != 8 ||
		unsafe.Offsetof(s.ExpirationTime) != 16 || unsafe.Offsetof(s.TokenType) != 24 || unsafe.Offsetof(s.ImpersonationLevel) != 28 ||
		unsafe.Offsetof(s.DynamicCharged) != 32 || unsafe.Offsetof(s.DynamicAvailable) != 36 || unsafe.Offsetof(s.GroupCount) != 40 ||
		unsafe.Offsetof(s.PrivilegeCount) != 44 || unsafe.Offsetof(s.ModifiedID) != 48 {
		t.Fatal("unexpected TOKEN_STATISTICS ABI")
	}
}
func TestMetadataPipeClientACLNoInstanceCreation(t *testing.T) {
	const sid = "S-1-5-21-123-456-789-1000"
	sd, e := windows.SecurityDescriptorFromString(metadataPipeSDDL(sid))
	if e != nil {
		t.Fatal(e)
	}
	d, _, e := sd.DACL()
	if e != nil || d == nil || d.AceCount != 3 {
		t.Fatal("DACL")
	}
	seen := false
	for i := uint32(0); i < uint32(d.AceCount); i++ {
		var a *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(d, i, &a) != nil || a == nil || a.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE {
			t.Fatal("ACE")
		}
		s := (*windows.SID)(unsafe.Pointer(&a.SidStart))
		if s.String() != sid {
			continue
		}
		if seen || a.Header.AceFlags != 0 || uint32(a.Mask) != metadataClientMask || uint32(a.Mask)&0x4 != 0 {
			t.Fatal("ordinary client can create another instance")
		}
		seen = true
	}
	if !seen {
		t.Fatal("missing precise client ACE")
	}
}
