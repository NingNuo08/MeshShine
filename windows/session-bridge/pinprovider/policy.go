// SPDX-License-Identifier: BSD-3-Clause
package pinprovider

import (
	"regexp"
	"strings"
)

var allowedOfficialVersion = regexp.MustCompile(`^(1\.104\.6|1\.106\.7)(?:\.0)?(?:-[a-zA-Z0-9.\-]+)?$`)

func officialVersion(s string) bool { return len(s) <= 100 && allowedOfficialVersion.MatchString(s) }
func fixedVersion(ms, ls uint32) (string, bool) {
	if ms == 0x00010068 && ls == 0x00060000 {
		return "1.104.6", true
	}
	if ms == 0x0001006a && ls == 0x00070000 {
		return "1.106.7", true
	}
	return "", false
}
func versionMatchesNumeric(s, numeric string) bool {
	return officialVersion(s) && (s == numeric || strings.HasPrefix(s, numeric+".0") || strings.HasPrefix(s, numeric+"-"))
}
func serviceConfigMatches(path, configured, account string) bool {
	return path != "" && (strings.EqualFold(configured, path) || strings.EqualFold(configured, "\""+path+"\"")) &&
		(strings.EqualFold(account, "LocalSystem") || strings.EqualFold(account, `NT AUTHORITY\SYSTEM`))
}
func validPipeName(s string) bool {
	return strings.EqualFold(s, `\ProtectedPrefix\Administrators\Tailscale\tailscaled`) ||
		strings.EqualFold(s, `\Device\NamedPipe\ProtectedPrefix\Administrators\Tailscale\tailscaled`)
}

// FILE_PIPE_LOCAL_INFORMATION layout: configuration, state and end must
// explicitly report full duplex, connected, and client side respectively.
// Buffered bytes are not proof of a live connection.
func validPipeState(info [10]uint32) bool { return info[1] == 2 && info[8] == 3 && info[9] == 0 }
