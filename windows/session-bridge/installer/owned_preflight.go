// SPDX-License-Identifier: BSD-3-Clause
package installer

const (
	ownedHeld        = "held"
	ownedUntrusted   = "untrusted"
	ownedUnavailable = "unavailable"
	ownedRunning     = "running"
	ownedStopped     = "stopped"
)

// The only stdout wire shape permitted for an owned-service preflight.
// Version is deliberately empty until *all* ownership evidence is known.
type OwnedPreflight struct {
	Schema     int    `json:"schema"`
	State      string `json:"state"`
	Version    string `json:"version"`
	CanObserve bool   `json:"canObserve"`
}

func decideOwnedPreflight(anchor bool, code string, public, private, running bool) OwnedPreflight {
	result := OwnedPreflight{Schema: 1, State: ownedHeld}
	if !anchor {
		return result
	}
	if code == ownedUnavailable {
		result.State = ownedUnavailable
		return result
	}
	if code == ownedUntrusted || !public {
		result.State = ownedUntrusted
		return result
	}
	if code != "" || !private {
		return result
	}
	result.Version = "1.106.7"
	if running {
		result.State = ownedRunning
		result.CanObserve = true
	} else {
		result.State = ownedStopped
	}
	return result
}
