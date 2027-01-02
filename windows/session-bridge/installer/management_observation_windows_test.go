//go:build windows && meshshine_observe_management

// SPDX-License-Identifier: BSD-3-Clause
// This is an observer-only TEST. No method in this file can install, start,
// stop, sign, or modify anything. It is never part of a shipping binary.
package installer

import (
	"os"
	"testing"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
)

type managementObservation struct {
	machine64, machine32, current, profiles presence
	joinOK                                  bool
	joinKind                                uint32
	aadAPI, aadOK, aadInfo                  bool
	enrollment                              presence
	nonempty                                bool
}

func (s managementObservation) localPolicyClear() bool {
	return mergePresence(s.machine64, s.machine32, s.current, s.profiles) == absent
}
func (s managementObservation) domainClear() bool {
	return s.joinOK && s.joinKind == windows.NetSetupWorkgroupName
}
func (s managementObservation) aadClear() bool {
	return s.aadAPI && s.aadOK && !s.aadInfo
}
func (s managementObservation) enrollmentClear() bool {
	return s.enrollment == absent || (s.enrollment == present && !s.nonempty)
}
func (s managementObservation) unmanaged() bool {
	return s.localPolicyClear() && s.domainClear() && s.aadClear() && s.enrollmentClear()
}

const observeBranch = "refs/heads/lab/windows-management-observe-20270102"

func observerScope(env func(string) string) bool {
	for k, v := range map[string]string{
		"GITHUB_ACTIONS": "true", "CI": "true", "RUNNER_ENVIRONMENT": "github-hosted",
		"RUNNER_OS": "Windows", "RUNNER_ARCH": "X64", "ImageOS": "win25-vs2026",
		"GITHUB_JOB": "observe", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_EVENT_NAME": "push",
		"GITHUB_REPOSITORY": "NingNuo08/MeshShine", "GITHUB_REF": observeBranch,
		"MESHSHINE_OBSERVE_MANAGEMENT": "metadata-booleans-only",
	} {
		if env(k) != v {
			return false
		}
	}
	return true
}

func inspectManagement() managementObservation {
	var s managementObservation
	const path = `SOFTWARE\Policies\Tailscale`
	s.machine64 = regState(registry.LOCAL_MACHINE, path, registry.WOW64_64KEY)
	s.machine32 = regState(registry.LOCAL_MACHINE, path, registry.WOW64_32KEY)
	s.current = regState(registry.CURRENT_USER, path, 0)
	// Exactly the aggregate used by officialMarkers, including unknown for an
	// unavailable profile. Do not load hives or emit their names or values.
	_, s.profiles = legacyAndUserMarkers()

	var name *uint16
	e := windows.NetGetJoinInformation(nil, &name, &s.joinKind)
	s.joinOK = e == nil
	if name != nil {
		_ = windows.NetApiBufferFree((*byte)(unsafe.Pointer(name)))
	}

	net := windows.NewLazySystemDLL("netapi32.dll")
	get, free := net.NewProc("NetGetAadJoinInformation"), net.NewProc("NetFreeAadJoinInformation")
	s.aadAPI = get.Find() == nil && free.Find() == nil
	if s.aadAPI {
		var info uintptr
		r, _, _ := get.Call(0, uintptr(unsafe.Pointer(&info)))
		s.aadOK = r == 0
		s.aadInfo = info != 0
		if info != 0 {
			free.Call(info)
		} // Never dereference join/tenant/user details.
	}
	names, state := boundedSubkeys(registry.LOCAL_MACHINE, `SOFTWARE\Microsoft\Enrollments`, registry.WOW64_64KEY)
	s.enrollment, s.nonempty = state, state == present && len(names) != 0
	return s
}

func TestHostedManagementObservation(t *testing.T) {
	if !observerScope(os.Getenv) {
		t.Fatal("HOLD: not the specified one-time hosted observer")
	}
	s := inspectManagement()
	// A later repeat can disagree if the image or local markers change. That is
	// an inconclusive observation, never permission to change the gate.
	_, _, actual := officialMarkers()
	stat := func(k string, p presence) {
		t.Logf("observe %s_known=%t", k, p != unknown)
		t.Logf("observe %s_present=%t", k, p == present)
	}
	stat("policy_machine64", s.machine64)
	stat("policy_machine32", s.machine32)
	stat("policy_current_user", s.current)
	stat("per_profile_markers", s.profiles)
	t.Logf("observe join_query_succeeded=%t", s.joinOK)
	t.Logf("observe join_kind_workgroup=%t", s.domainClear())
	t.Logf("observe join_kind_domain=%t", s.joinOK && s.joinKind == windows.NetSetupDomainName)
	t.Logf("observe join_kind_unjoined=%t", s.joinOK && s.joinKind == windows.NetSetupUnjoined)
	t.Logf("observe aad_api_available=%t", s.aadAPI)
	t.Logf("observe aad_query_succeeded=%t", s.aadOK)
	t.Logf("observe aad_record_present=%t", s.aadOK && s.aadInfo)
	stat("enrollment_parent", s.enrollment)
	t.Logf("observe enrollment_has_children=%t", s.nonempty)
	t.Logf("observe policy_clear=%t", s.localPolicyClear())
	t.Logf("observe domain_clear=%t", s.domainClear())
	t.Logf("observe aad_clear=%t", s.aadClear())
	t.Logf("observe enrollment_clear=%t", s.enrollmentClear())
	t.Logf("observe reconstructed_unmanaged=%t", s.unmanaged())
	t.Logf("observe actual_unmanaged=%t", actual)
	t.Logf("observe repeat_consistent=%t", actual == s.unmanaged())
	if actual != s.unmanaged() {
		t.Fatal("HOLD: repeat inconsistent")
	}
	// The observation is valid whether unmanaged is false or true. No install
	// test follows. A green observer run is not a green installation.
}

// No Windows API called here: only synthetic truth-table and scope fixtures.
func TestManagementObservationContract(t *testing.T) {
	yes := managementObservation{machine64: absent, machine32: absent, current: absent, profiles: absent,
		joinOK: true, joinKind: windows.NetSetupWorkgroupName, aadAPI: true, aadOK: true, enrollment: absent}
	type mut func(*managementObservation)
	for _, tc := range []struct {
		name   string
		change mut
		want   bool
	}{
		{"clean", func(s *managementObservation) {}, true},
		{"empty_enrollment_parent", func(s *managementObservation) { s.enrollment = present }, true},
		{"machine64_policy", func(s *managementObservation) { s.machine64 = present }, false},
		{"unknown_machine32_policy", func(s *managementObservation) { s.machine32 = unknown }, false},
		{"user_policy", func(s *managementObservation) { s.current = present }, false},
		{"profile_marker", func(s *managementObservation) { s.profiles = present }, false},
		{"unreadable_profile", func(s *managementObservation) { s.profiles = unknown }, false},
		{"join_query_failed", func(s *managementObservation) { s.joinOK = false }, false},
		{"domain", func(s *managementObservation) { s.joinKind = windows.NetSetupDomainName }, false},
		{"unjoined", func(s *managementObservation) { s.joinKind = windows.NetSetupUnjoined }, false},
		{"unknown_join_kind", func(s *managementObservation) { s.joinKind = windows.NetSetupUnknownStatus }, false},
		{"missing_aad_api", func(s *managementObservation) { s.aadAPI = false }, false},
		{"failed_aad_query", func(s *managementObservation) { s.aadOK = false }, false},
		{"aad_record", func(s *managementObservation) { s.aadInfo = true }, false},
		{"unreadable_enrollment", func(s *managementObservation) { s.enrollment = unknown }, false},
		{"enrollment_children", func(s *managementObservation) { s.enrollment = present; s.nonempty = true }, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := yes
			tc.change(&s)
			if s.unmanaged() != tc.want {
				t.Fatal("unexpected verdict")
			}
		})
	}
	base := map[string]string{
		"GITHUB_ACTIONS": "true", "CI": "true", "RUNNER_ENVIRONMENT": "github-hosted", "RUNNER_OS": "Windows", "RUNNER_ARCH": "X64", "ImageOS": "win25-vs2026",
		"GITHUB_JOB": "observe", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_EVENT_NAME": "push", "GITHUB_REPOSITORY": "NingNuo08/MeshShine", "GITHUB_REF": observeBranch,
		"MESHSHINE_OBSERVE_MANAGEMENT": "metadata-booleans-only",
	}
	if !observerScope(func(k string) string { return base[k] }) {
		t.Fatal("positive scope fixture")
	}
	for k := range base {
		t.Run("reject_wrong_"+k, func(t *testing.T) {
			if observerScope(func(key string) string {
				if key == k {
					return "wrong"
				}
				return base[key]
			}) {
				t.Fatal("unexpected host permitted")
			}
		})
	}
}
