// Package firstloginplan exposes a fail-closed availability decision for a
// first-ever login to an isolated, package-owned Windows service. It does not
// implement LocalAPI transport, login, browser launch, or service management.
package firstloginplan

type Reason string

const AtomicReadinessUnavailable Reason = "atomic-readiness-unavailable"

// Decision only describes feature availability; it is never authorization.
type Decision struct {
	Available bool
	Reason    Reason
}

// Availability deliberately has no inputs. Stock v1.106.7 offers no proven
// atomic guard spanning successful Start and the subsequent interactive call.
// Even an owned service, expected state and live watcher are insufficient.
// HOLD before the first mutation; a test-only fake cannot enable production.
func Availability() Decision {
	return Decision{Available: false, Reason: AtomicReadinessUnavailable}
}
