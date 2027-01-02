// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"bufio"
	"context"
	"encoding/json"
	"net"
	"os"
	"path/filepath"
	"strings"
	"time"
	"unsafe"

	winio "github.com/tailscale/go-winio"
	"golang.org/x/sys/windows"
	"meshshine.local/windows-session/installer"
	"meshshine.local/windows-session/metabroker"
	"meshshine.local/windows-session/pinplan"
)

// No caller or environment can enable this. The signed helper, authenticated
// client-side launch binding and actual split-token VM validation are gates.
// Do not run this endpoint or trigger UAC on an existing machine.
const metadataBrokerReleaseEnabled = false

type brokerTokenStats struct {
	TokenID, AuthenticationID                                                                   windows.LUID
	ExpirationTime                                                                              int64
	TokenType, ImpersonationLevel, DynamicCharged, DynamicAvailable, GroupCount, PrivilegeCount uint32
	ModifiedID                                                                                  windows.LUID
}
type brokerScope struct {
	SID      string
	Auth     windows.LUID
	Session  uint32
	Elevated bool
}

func readBrokerScope(token windows.Token) (brokerScope, bool) {
	u, e := token.GetTokenUser()
	if e != nil || u == nil || u.User.Sid == nil || !u.User.Sid.IsValid() {
		return brokerScope{}, false
	}
	sid := u.User.Sid.String()
	if !strings.HasPrefix(sid, "S-1-5-21-") && !strings.HasPrefix(sid, "S-1-12-1-") {
		return brokerScope{}, false
	}
	var st brokerTokenStats
	var n uint32
	if windows.GetTokenInformation(token, windows.TokenStatistics, (*byte)(unsafe.Pointer(&st)), uint32(unsafe.Sizeof(st)), &n) != nil || n != uint32(unsafe.Sizeof(st)) || st.TokenType != 1 || st.AuthenticationID == (windows.LUID{}) {
		return brokerScope{}, false
	}
	var session, elev uint32
	if windows.GetTokenInformation(token, windows.TokenSessionId, (*byte)(unsafe.Pointer(&session)), 4, &n) != nil || n != 4 || session == 0 {
		return brokerScope{}, false
	}
	if windows.GetTokenInformation(token, windows.TokenElevation, (*byte)(unsafe.Pointer(&elev)), 4, &n) != nil || n != 4 || elev > 1 {
		return brokerScope{}, false
	}
	return brokerScope{sid, st.AuthenticationID, session, elev == 1}, true
}

// Require the elevated helper's *linked* ordinary token. Different admin
// credentials / over-the-shoulder elevation cannot authorize another account.
func linkedBrokerScope() (brokerScope, bool) {
	current := windows.GetCurrentProcessToken()
	scope, ok := readBrokerScope(current)
	if !ok || !scope.Elevated {
		return brokerScope{}, false
	}
	linked, e := current.GetLinkedToken()
	if e != nil {
		return brokerScope{}, false
	}
	defer linked.Close()
	ordinary, ok := readBrokerScope(linked)
	return ordinary, ok && !ordinary.Elevated && ordinary.SID == scope.SID && ordinary.Session == scope.Session
}
func processScope(h windows.Handle) (brokerScope, bool) {
	var t windows.Token
	if windows.OpenProcessToken(h, windows.TOKEN_QUERY, &t) != nil {
		return brokerScope{}, false
	}
	defer t.Close()
	return readBrokerScope(t)
}
func processImage(h windows.Handle) (string, bool) {
	b := make([]uint16, 32768)
	n := uint32(len(b))
	if windows.QueryFullProcessImageName(h, 0, &b[0], &n) != nil || n == 0 || n >= uint32(len(b)) {
		return "", false
	}
	p := windows.UTF16ToString(b[:n])
	return p, localPath(p)
}
func creation(h windows.Handle) (windows.Filetime, bool) {
	var c, ex, k, u windows.Filetime
	e := windows.GetProcessTimes(h, &c, &ex, &k, &u)
	return c, e == nil && fileTime(c) != 0 && fileTime(ex) == 0
}

type metadataClient struct {
	pipe, process, file windows.Handle
	pid                 uint32
	began               windows.Filetime
	path, fileID        string
	info                windows.ByHandleFileInformation
	scope               brokerScope
}

func (c *metadataClient) Close() {
	if c.file != 0 && c.file != windows.InvalidHandle {
		windows.CloseHandle(c.file)
		c.file = 0
	}
	if c.process != 0 && c.process != windows.InvalidHandle {
		windows.CloseHandle(c.process)
		c.process = 0
	}
}
func (c *metadataClient) Fresh() bool {
	if c.process == 0 || c.file == 0 || !runningProcess(c.process, c.pid) {
		return false
	}
	var pid uint32
	if windows.GetNamedPipeClientProcessId(c.pipe, &pid) != nil || pid != c.pid {
		return false
	}
	scope, ok := processScope(c.process)
	if !ok || scope != c.scope {
		return false
	}
	current, ok := processImage(c.process)
	if !ok || !strings.EqualFold(current, c.path) {
		return false
	}
	began, ok := creation(c.process)
	if !ok || began != c.began {
		return false
	}
	info, e := fixedInfo(c.file, c.path, false)
	id, e2 := fileID(c.file)
	return e == nil && e2 == nil && id == c.fileID && info.LastWriteTime == c.info.LastWriteTime && info.CreationTime == c.info.CreationTime && info.FileSizeHigh == c.info.FileSizeHigh && info.FileSizeLow == c.info.FileSizeLow
}
func authenticateMetadataClient(conn net.Conn, ordinary brokerScope) (*metadataClient, error) {
	fd, ok := conn.(interface{ Fd() uintptr })
	if !ok {
		return nil, denied
	}
	pipe := windows.Handle(fd.Fd())
	var flags, pid uint32
	if windows.GetNamedPipeInfo(pipe, &flags, nil, nil, nil) != nil || flags&1 == 0 || windows.GetNamedPipeClientProcessId(pipe, &pid) != nil || pid == 0 || pid == windows.GetCurrentProcessId() {
		return nil, denied
	}
	// The process is determined by the accepted kernel pipe, not a wire PID.
	p, e := windows.OpenProcess(windows.PROCESS_QUERY_LIMITED_INFORMATION|windows.PROCESS_DUP_HANDLE|windows.SYNCHRONIZE, false, pid)
	if e != nil {
		return nil, denied
	}
	c := &metadataClient{pipe: pipe, process: p, pid: pid, scope: ordinary}
	ok = false
	defer func() {
		if !ok {
			c.Close()
		}
	}()
	scope, yes := processScope(p)
	if !yes || scope != ordinary || scope.Elevated || !runningProcess(p, pid) {
		return nil, denied
	}
	c.began, yes = creation(p)
	if !yes {
		return nil, denied
	}
	c.path, yes = processImage(p)
	if !yes {
		return nil, denied
	}
	c.file, e = openFixed(c.path, false)
	if e != nil {
		return nil, denied
	}
	c.info, e = fixedInfo(c.file, c.path, false)
	if e != nil || fileTime(c.info.CreationTime) > fileTime(c.began) || fileTime(c.info.LastWriteTime) > fileTime(c.began) {
		return nil, denied
	}
	c.fileID, e = fileID(c.file)
	if e != nil {
		return nil, denied
	}
	peerDigest, e := hashImage(c.file, c.info)
	if e != nil {
		return nil, denied
	}
	// Both processes must run the same fixed protected installed image, separately proven by
	// installer.VerifyRunningOwnedCore. Compare actual PE bytes, not names.
	self, e := os.Executable()
	if e != nil || !localPath(self) || !strings.EqualFold(c.path, self) {
		return nil, denied
	}
	selfFile, e := openFixed(self, false)
	if e != nil {
		return nil, denied
	}
	defer windows.CloseHandle(selfFile)
	selfInfo, e := fixedInfo(selfFile, self, false)
	if e != nil {
		return nil, denied
	}
	selfDigest, e := hashImage(selfFile, selfInfo)
	ownID, idErr := fileID(selfFile)
	if e != nil || idErr != nil || ownID != c.fileID || selfDigest != peerDigest || !safeACL(c.file, false) || !c.Fresh() {
		return nil, denied
	}
	ok = true
	return c, nil
}

// This borrowed view has *no* data read/write functionality. The only caller
// is nativeSource.collect, which inspects the actual pipe handle metadata.
type metadataPipe struct{ h windows.Handle }

func (c metadataPipe) Fd() uintptr                      { return uintptr(c.h) }
func (c metadataPipe) Read([]byte) (int, error)         { return 0, denied }
func (c metadataPipe) Write([]byte) (int, error)        { return 0, denied }
func (c metadataPipe) Close() error                     { return denied }
func (c metadataPipe) LocalAddr() net.Addr              { return nil }
func (c metadataPipe) RemoteAddr() net.Addr             { return nil }
func (c metadataPipe) SetDeadline(time.Time) error      { return denied }
func (c metadataPipe) SetReadDeadline(time.Time) error  { return denied }
func (c metadataPipe) SetWriteDeadline(time.Time) error { return denied }

type metadataObserver struct {
	client   *metadataClient
	provider *Provider
}

func (o *metadataObserver) ClientFresh() bool { return o.client.Fresh() }
func (o *metadataObserver) Bootstrap() (pinplan.Image, error) {
	if !o.ClientFresh() || !o.provider.parentValid(false) {
		return pinplan.Image{}, denied
	}
	return o.provider.expected, nil
}
func (o *metadataObserver) Evidence(handle uint64) (pinplan.Evidence, error) {
	if !o.ClientFresh() || handle == 0 || handle >= 1<<63 {
		return pinplan.Evidence{}, denied
	}
	var duplicate windows.Handle
	// Only the authenticated bridge process's own existing handle. Never
	// accept arbitrary PID/path, never copy data, never export a handle.
	if windows.DuplicateHandle(o.client.process, windows.Handle(handle), windows.CurrentProcess(), &duplicate, 0, false, windows.DUPLICATE_SAME_ACCESS) != nil {
		return pinplan.Evidence{}, denied
	}
	defer windows.CloseHandle(duplicate)
	var pipeClient uint32
	if windows.GetNamedPipeClientProcessId(duplicate, &pipeClient) != nil || pipeClient != o.client.pid {
		return pinplan.Evidence{}, denied
	}
	e, ok := o.provider.collect(metadataPipe{duplicate})
	// Do not hold a duplicate across calls: that would extend the original
	// watch's lifetime, and might preserve the old Tailscale user session.
	if !ok || !o.ClientFresh() {
		return pinplan.Evidence{}, denied
	}
	return e, nil
}
func (o *metadataObserver) Close() { o.provider.Close(); o.client.Close() }

// ServeOwnedMetadataBroker is release-source-only. It neither elevates itself,
// launches a second service nor opens any LocalAPI connection. Future ordinary
// client must authenticate the exact separately consented UAC child process,
// then own its private connection; there is deliberately no launcher today.
func ServeOwnedMetadataBroker(ctx context.Context, nonce string) error {
	if !metadataBrokerReleaseEnabled || !validHash(nonce) {
		return denied
	}
	proof, e := installer.VerifyRunningOwnedCore()
	if e != nil {
		return denied
	}
	self, e := os.Executable()
	expected := filepath.Join(filepath.Dir(filepath.Dir(proof.Path)), "Client", "MeshShine.Session.exe")
	if e != nil || !strings.EqualFold(self, expected) || !localPath(self) {
		return denied
	}
	ordinary, ok := linkedBrokerScope()
	if !ok {
		return denied
	}
	// Only this local protected namespace. go-winio uses FILE_CREATE for first
	// instance and FILE_PIPE_REJECT_REMOTE_CLIENTS. SID derives from token.
	name := `\\.\pipe\ProtectedPrefix\Administrators\MeshShine\Metadata.` + nonce
	sddl := metadataPipeSDDL(ordinary.SID)
	listener, e := winio.ListenPipe(name, &winio.PipeConfig{SecurityDescriptor: sddl, InputBufferSize: 1024, OutputBufferSize: 1024})
	if e != nil {
		return denied
	}
	defer listener.Close()
	waitCtx, cancel := context.WithTimeout(ctx, time.Minute)
	defer cancel()
	stop := context.AfterFunc(waitCtx, func() { listener.Close() })
	conn, e := listener.Accept()
	stop()
	if e != nil || waitCtx.Err() != nil {
		return denied
	}
	defer conn.Close()
	// Only one authenticated peer; close the listener and never accept another.
	listener.Close()
	client, e := authenticateMetadataClient(conn, ordinary)
	if e != nil {
		return denied
	}
	defer client.Close()
	provider, e := newFixedSource(proof.Path, &proof)
	if e != nil {
		return denied
	}
	defer provider.Close()
	observer := &metadataObserver{client, provider}
	session := metabroker.NewSession(observer, time.Now())
	defer session.Close()
	if conn.SetDeadline(time.Now().Add(metabroker.MaxLifetime)) != nil {
		return denied
	}
	stop = context.AfterFunc(ctx, func() { conn.Close() })
	defer stop()
	scanner := bufio.NewScanner(conn)
	scanner.Buffer(make([]byte, metabroker.MaxMessage+1), metabroker.MaxMessage+1)
	for scanner.Scan() {
		reply := session.Handle(scanner.Bytes())
		raw, e := json.Marshal(reply)
		if e != nil || metabroker.WriteFrame(conn, raw) != nil || !reply.OK {
			return denied
		}
		if session.Closed() {
			return nil
		}
	}
	return nil
}

// Exact client rights: READ_DATA, WRITE_DATA, READ_ATTRIBUTES,
// READ_CONTROL and SYNCHRONIZE, never FILE_CREATE_PIPE_INSTANCE (0x4).
// Generic write maps to that instance-creation right for named pipes.
// The future client must open these precise bits, not GENERIC_WRITE;
// any unsupported access or client-PID query must fail closed.
const metadataClientMask = uint32(0x00120083)

func metadataPipeSDDL(sid string) string {
	return "D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;0x00120083;;;" + sid + ")"
}
