// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"encoding/binary"
	"net"
	"unsafe"

	"golang.org/x/sys/windows"
	"meshshine.local/windows-session/pinplan"
)

// FilePipeLocalInformation (24), FILE_PIPE_LOCAL_INFORMATION has ten ULONGs.
// MSDN's IoIsOperationSynchronous explicitly documents metadata queries as
// synchronous even on overlapped handles. We read neither payload nor identity.
func pipeConnected(h windows.Handle) bool {
	const filePipeLocalInformation = 24
	var info [10]uint32
	var ios windows.IO_STATUS_BLOCK
	err := windows.NtQueryInformationFile(h, &ios, (*byte)(unsafe.Pointer(&info[0])), uint32(unsafe.Sizeof(info)), filePipeLocalInformation)
	return err == nil && ios.Status == 0 && ios.Information == unsafe.Sizeof(info) &&
		validPipeState(info)
}

func (s *nativeSource) pipe(conn net.Conn) (pipeEvidence, error) {
	// Caller owns and serializes the actual already-open pipe connection.
	// No dial, bytes sent/consumed, alternate path or process name fallback.
	fd, ok := conn.(interface{ Fd() uintptr })
	if !ok {
		return pipeEvidence{}, denied
	}
	h := windows.Handle(fd.Fd())
	if h == 0 || h == windows.InvalidHandle {
		return pipeEvidence{}, denied
	}
	typ, err := windows.GetFileType(h)
	if err != nil || typ != windows.FILE_TYPE_PIPE {
		return pipeEvidence{}, denied
	}
	var flags uint32
	if windows.GetNamedPipeInfo(h, &flags, nil, nil, nil) != nil || flags&1 != 0 {
		return pipeEvidence{}, denied
	}
	buf := make([]byte, 4096)
	if windows.GetFileInformationByHandleEx(h, windows.FileNameInfo, &buf[0], uint32(len(buf))) != nil {
		return pipeEvidence{}, denied
	}
	n := binary.LittleEndian.Uint32(buf[:4])
	if n == 0 || n%2 != 0 || n > uint32(len(buf)-4) {
		return pipeEvidence{}, denied
	}
	u := make([]uint16, n/2)
	for i := range u {
		u[i] = binary.LittleEndian.Uint16(buf[4+2*i:])
		if u[i] == 0 {
			return pipeEvidence{}, denied
		}
	}
	if !validPipeName(windows.UTF16ToString(u)) {
		return pipeEvidence{}, denied
	}
	var pid, again uint32
	if !pipeConnected(h) || windows.GetNamedPipeServerProcessId(h, &pid) != nil || pid == 0 {
		return pipeEvidence{}, denied
	}
	// Query the actual connected state again, not PeekNamedPipe success:
	// a closing pipe with buffered data is not an active watch.
	if windows.GetNamedPipeServerProcessId(h, &again) != nil || pid != again || !pipeConnected(h) {
		return pipeEvidence{}, denied
	}
	return pipeEvidence{path: pinplan.ProtectedPipe, pid: pid, alive: true}, nil
}
