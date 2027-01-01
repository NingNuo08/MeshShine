// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"meshshine.local/windows-session/installer"
	"os"
)

func main() { os.Exit(installer.RunProduction(os.Args[1:], os.Stdin, os.Stdout)) }
