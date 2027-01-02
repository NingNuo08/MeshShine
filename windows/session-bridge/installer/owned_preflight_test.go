// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"encoding/json"
	"testing"
)

func TestOwnedPreflightFailClosed(t *testing.T) {
	for _, x := range []struct {
		name                     string
		anchor                   bool
		error                    string
		public, private, running bool
		want                     string
		observe                  bool
		version                  string
	}{
		{"missing anchor", false, "", true, true, true, ownedHeld, false, ""},
		{"missing anchor despite unavailable", false, ownedUnavailable, false, false, false, ownedHeld, false, ""},
		{"fixed package absent", true, ownedUnavailable, false, false, false, ownedUnavailable, false, ""},
		{"package hash/receipt mismatch", true, ownedUntrusted, true, true, true, ownedUntrusted, false, ""},
		{"public only private unknown", true, "", true, false, true, ownedHeld, false, ""},
		{"private only never sufficient", true, "", false, true, true, ownedUntrusted, false, ""},
		{"unknown code", true, "future", true, true, true, ownedHeld, false, ""},
		{"verified stopped", true, "", true, true, false, ownedStopped, false, "1.106.7"},
		{"verified running", true, "", true, true, true, ownedRunning, true, "1.106.7"},
	} {
		t.Run(x.name, func(t *testing.T) {
			got := decideOwnedPreflight(x.anchor, x.error, x.public, x.private, x.running)
			if got != (OwnedPreflight{1, x.want, x.version, x.observe}) {
				t.Fatal(got)
			}
		})
	}
}
func TestOwnedPreflightOutputNoIdentity(t *testing.T) {
	b, e := json.Marshal(decideOwnedPreflight(false, "", false, false, false))
	if e != nil || string(b) != `{"schema":1,"state":"held","version":"","canObserve":false}` {
		t.Fatalf("%s %v", b, e)
	}
}
