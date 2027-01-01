//go:build windows && !meshshine_release

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"fmt"
	"io"
	"os"
)

// The experiment binary never references the machine adapter, even when
// the installed source includes it. A release tag alone cannot enable
// production: the compile-time publisher anchor is still absent.
func RunProduction(args []string, stdin *os.File, out io.Writer) int {
	fmt.Fprintln(out, "Experimental installer source build: installation disabled; no trusted release identity.")
	return 3
}
