// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package main

import "testing"

func TestFirstLoginNoAuthorityInExperiment(t *testing.T) {
	for i := 0; i < 2; i++ {
		url, result := firstLoginLab(t.Context(), firstLoginConsent{true, true, true})
		if url != "" || result != "first-login-held" || firstLoginUsed.Load() {
			t.Fatal("experiment must refuse before any provider or request")
		}
	}
}
