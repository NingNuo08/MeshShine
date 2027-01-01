//go:build !windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"os"
	"path/filepath"
)

func safeLocalPath(p string) bool {
	if !filepath.IsAbs(p) {
		return false
	}
	for cur := p; ; cur = filepath.Dir(cur) {
		s, e := os.Lstat(cur)
		if e != nil || s.Mode()&os.ModeSymlink != 0 {
			return false
		}
		if filepath.Dir(cur) == cur {
			return true
		}
	}
}
func hostEvidence() Evidence { return unknownEvidence() }
