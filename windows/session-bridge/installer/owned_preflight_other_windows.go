//go:build windows && !amd64

// SPDX-License-Identifier: BSD-3-Clause
package installer

func ProbeOwnedPreflight() OwnedPreflight {
	return decideOwnedPreflight(false, "", false, false, false)
}
