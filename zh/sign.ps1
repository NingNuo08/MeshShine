param([Parameter(Mandatory=$true)][string]$Version)
$ErrorActionPreference='Stop'
$tools=Join-Path $env:ANDROID_HOME 'build-tools\36.0.0'
$private=Join-Path $env:USERPROFILE '.android\tailscale-zh'
New-Item -ItemType Directory -Force $private | Out-Null
$key=Join-Path $private 'release.p12'
$secret=Join-Path $private 'release.dpapi'
if (!(Test-Path $key)) {
    if (Test-Path $secret) { throw 'Restore original release.p12 first' }
    $bytes=New-Object byte[] 32
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force | ConvertFrom-SecureString | Set-Content $secret
}
$credential=New-Object PSCredential('local',(Get-Content $secret|ConvertTo-SecureString))
$env:TSZH_KEY=$credential.GetNetworkCredential().Password
try {
    if (!(Test-Path $key)) {
        keytool -genkeypair -keystore $key -storetype PKCS12 -storepass:env TSZH_KEY -alias zh -keyalg RSA -keysize 3072 -validity 12000 -dname 'CN=Tailscale ZH Local'
        if ($LASTEXITCODE) {throw 'Key generation failed'}
    }
    $apk=Get-ChildItem android/build/outputs/apk/release/*-unsigned.apk
    if (@($apk).Count -ne 1) {throw 'Expected one unsigned release'}
    $out="Tailscale-ZH-$Version.apk"
    & "$tools\apksigner.bat" sign --ks $key --ks-pass env:TSZH_KEY --out $out $apk.FullName
    if ($LASTEXITCODE) {throw 'Signing failed'}
    & "$tools\apksigner.bat" verify --print-certs $out
    if ($LASTEXITCODE) {throw 'Signature verification failed'}
    python zh/check.py $out
    if ($LASTEXITCODE) {throw 'Verification failed'}
} finally {Remove-Item Env:TSZH_KEY}
