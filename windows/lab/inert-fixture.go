// SPDX-License-Identifier: BSD-3-Clause
// INERT LAB FIXTURE ONLY. No VPN, service control, driver, network or I/O.
// The CI smoke registers a demand-stopped service pointing to this image,
// but never runs the image. Even accidental invocation exits immediately.
package main

import "os"

func main() { os.Exit(125) }
