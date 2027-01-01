// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"encoding/binary"
	"fmt"
	"unsafe"

	"golang.org/x/sys/windows"
)

func versionField(b []byte, field string, words bool) ([]byte, bool) {
	var ptr unsafe.Pointer
	var n uint32
	if windows.VerQueryValue(unsafe.Pointer(&b[0]), field, unsafe.Pointer(&ptr), &n) != nil || n == 0 || ptr == nil {
		return nil, false
	}
	start, addr := uintptr(unsafe.Pointer(&b[0])), uintptr(ptr)
	if addr < start || addr-start >= uintptr(len(b)) {
		return nil, false
	}
	length := uint64(n)
	if words {
		length *= 2
		if addr%2 != 0 {
			return nil, false
		}
	}
	off := uint64(addr - start)
	if length > uint64(len(b))-off {
		return nil, false
	}
	return b[off : off+length], true
}
func checkOfficialVersion(path string) bool {
	var h windows.Handle
	n, err := windows.GetFileVersionInfoSize(path, &h)
	if err != nil || n == 0 || n > 1<<20 {
		return false
	}
	b := make([]byte, n)
	if windows.GetFileVersionInfo(path, 0, n, unsafe.Pointer(&b[0])) != nil {
		return false
	}
	fixed, ok := versionField(b, `\`, false)
	if !ok || len(fixed) < 52 || binary.LittleEndian.Uint32(fixed[:4]) != 0xfeef04bd {
		return false
	}
	ms, ls := binary.LittleEndian.Uint32(fixed[8:12]), binary.LittleEndian.Uint32(fixed[12:16])
	numeric, ok := fixedVersion(ms, ls)
	if !ok || binary.LittleEndian.Uint32(fixed[16:20]) != ms || binary.LittleEndian.Uint32(fixed[20:24]) != ls {
		return false
	}
	t, ok := versionField(b, `\VarFileInfo\Translation`, false)
	if !ok || len(t)%4 != 0 || len(t) > 256 {
		return false
	}
	foundFile, foundProduct := false, false
	for len(t) > 0 {
		lang, code := binary.LittleEndian.Uint16(t[:2]), binary.LittleEndian.Uint16(t[2:4])
		t = t[4:]
		for _, key := range []string{"FileVersion", "ProductVersion"} {
			f, ok := versionField(b, fmt.Sprintf(`\StringFileInfo\%04x%04x\%s`, lang, code, key), true)
			if !ok {
				continue
			}
			u := make([]uint16, len(f)/2)
			for i := range u {
				u[i] = binary.LittleEndian.Uint16(f[2*i:])
			}
			if len(u) < 2 || u[len(u)-1] != 0 {
				return false
			}
			for _, v := range u[:len(u)-1] {
				if v == 0 {
					return false
				}
			}
			if !versionMatchesNumeric(windows.UTF16ToString(u[:len(u)-1]), numeric) {
				return false
			}
			if key == "FileVersion" {
				foundFile = true
			} else {
				foundProduct = true
			}
		}
	}
	return foundFile && foundProduct
}
