# Read-only Bootstrap experiment, not an installer

This Go program deliberately contains no installer, upgrade, uninstaller, elevation or Windows service/driver write code. It will not authorize installation even in a clean synthetic host. The only available argument is `--dry-run`, which reads only fixed local metadata and returns known present/absent/unknown. It does not connect to a named pipe, start the daemon, open a browser, read state/account data, or touch network/proxy settings. Cross-user legacy state and actual protected-pipe ownership are intentionally unproved in the ordinary-user preview. A pre-existing/uncertain official service/file/state/registry marker remains blocked. Output includes no paths, PIDs or user identity.

The candidate's compiled-in expected SHA256/size manifest covers exactly the twelve source-built core, proof, and frozen nested reference payloads. This is byte-integrity checking, not a publisher signature; the bootstrap and core are unsigned. `PAYLOAD-MANIFEST.json` is just human-readable evidence; it grants no authority. The 0.4 frontend/bridge nested ZIP is reference material, not adapted to this bundled engine. Never run payload binaries or use this package with the user's real VPN. Use isolated disposable Windows VM only after explicit authorization, and expect a blocked result.

    go test -mod=readonly ./...
    go vet -mod=readonly ./...
    GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -mod=readonly -buildvcs=false -trimpath -o /isolated/output/MeshShine.SetupPreview.exe .

The final source audit sets MESHSHINE_PREVIEW_TEST_ROOT to its exact staged package when compiling the Linux test binary; the test then checks the *actual* compiled payload manifest. Without this variable that optional audit test skips, while other pure tests run. The original candidate also executed only the Linux read-only program against the actual bundle, which returned payload integrity true, all Windows evidence unknown, install_authorized=false, exit 3. The Windows PE was cross-compiled and statically inspected, not executed.

Generate a new `payload_generated.go` from the exact same twelve-file staged package using the local `generate_payload.py`, then gofmt and re-run tests. If a core version, package contents or trust model changes, require a new independent audit; do not convert this research program into a privileged installer by changing a flag.
