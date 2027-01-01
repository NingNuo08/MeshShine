//go:build windows && meshshine_release

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"bufio"
	"crypto/ed25519"
	"fmt"
	"golang.org/x/sys/windows"
	"io"
	"meshshine.local/windows-session/installplan"
	"os"
	"strings"
)

// RunProduction has no alternate activation flag. This experiment is
// statically disabled before any machine metadata or system operation.
func RunProduction(args []string, stdin *os.File, out io.Writer) int {
	if !productionReleaseEnabled {
		fmt.Fprintln(out, "Experimental installer source build: installation disabled; no trusted release identity.")
		return 3
	}
	key, e := productionKey()
	if e != nil {
		fmt.Fprintln(out, "Experimental installer source build: no trusted production publisher key; installation disabled.")
		return 3
	}
	if len(args) != 1 || stdin == nil || !explicitlyElevatedUser() {
		fmt.Fprintln(out, "Explicit elevated interactive installation required; no auto-elevation.")
		return 3
	}
	var mode uint32
	if windows.GetConsoleMode(windows.Handle(stdin.Fd()), &mode) != nil {
		fmt.Fprintln(out, "Interactive console confirmation required; redirected consent refused.")
		return 3
	}
	req := installplan.Request{}
	phrase := ""
	switch args[0] {
	case "--install":
		req.Operation = installplan.Install
		phrase = "INSTALL MESHSHINE STOPPED SERVICE"
	case "--upgrade":
		req.Operation = installplan.Upgrade
		req.AllowInterruption = true
		phrase = "UPGRADE OWNED STOPPED MESHSHINE"
	case "--uninstall":
		req.Operation = installplan.UninstallKeepState
		req.AllowInterruption = true
		phrase = "UNINSTALL OWNED STOPPED MESHSHINE KEEP STATE"
	default:
		fmt.Fprintln(out, "Unknown operation; no installation.")
		return 3
	}
	fmt.Fprintln(out, "Existing official service, residual state or uncertain ownership will block. No automatic migration, daemon start, VPN or proxy change. Type:", phrase)
	line, e := bufio.NewReaderSize(stdin, 256).ReadSlice('\n')
	if e != nil || len(line) > 256 || strings.TrimSpace(string(line)) != phrase {
		return 3
	}
	req.ExplicitConfirm = true
	result := run(newWinAdapter(ed25519.PublicKey(key)), req)
	fmt.Fprintln(out, result.Reason)
	if result.RecoveryRequired {
		fmt.Fprintln(out, "Recovery required. Retain protected staging/receipt/journal; transaction:", result.TransactionID)
	}
	if result.Completed {
		return 0
	}
	return 3
}
