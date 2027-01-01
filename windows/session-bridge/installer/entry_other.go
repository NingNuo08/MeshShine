//go:build !windows

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"fmt"
	"io"
	"os"
)

func RunProduction(_ []string, _ *os.File, out io.Writer) int {
	fmt.Fprintln(out, "Windows-only experimental installer; no installation.")
	return 3
}
