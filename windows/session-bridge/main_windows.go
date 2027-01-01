//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"io"
	"log"
	"os"
)

func main() {
	// The bridge is a private ordinary-user child, never an installed service.
	// No request is issued until a valid open command is received from stdin.
	log.SetOutput(io.Discard)
	if len(os.Args) != 2 || os.Args[1] != "--stdio" {
		os.Exit(2)
	}
	os.Exit(serve(context.Background(), os.Stdin, os.Stdout, officialHTTP, officialPolicy, officialControlEvidence))
}
