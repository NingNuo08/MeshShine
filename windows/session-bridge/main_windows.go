//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"encoding/json"
	"io"
	"log"
	"meshshine.local/windows-session/installer"
	"os"
)

func main() {
	// The bridge is a private ordinary-user child, never an installed service.
	// No request is issued until a valid open command is received from stdin.
	log.SetOutput(io.Discard)
	if len(os.Args) == 2 && os.Args[1] == "--preflight-owned" {
		if json.NewEncoder(os.Stdout).Encode(installer.ProbeOwnedPreflight()) != nil {
			os.Exit(3)
		}
		return
	}
	if len(os.Args) != 2 {
		os.Exit(2)
	}
	// Fixed mode is bound by the parent's confirmed entry selection.
	// Legacy "--stdio" is deliberately official-only, never autodetection.
	var factory makeHTTP
	switch os.Args[1] {
	case "--stdio", "--stdio-official":
		factory = officialHTTP
	case "--stdio-owned":
		factory = ownedHTTP
	default:
		os.Exit(2)
	}
	os.Exit(serve(context.Background(), os.Stdin, os.Stdout, factory, officialPolicy, officialControlEvidence))
}
