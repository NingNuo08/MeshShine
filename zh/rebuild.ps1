param([Parameter(Mandatory=$true)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version,
      [switch]$CheckOnly)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$repo='https://github.com/tailscale/tailscale-android.git'
$refs=@(git ls-remote --tags --refs $repo "refs/tags/$Version-t*")
if ($LASTEXITCODE -or $refs.Count -ne 1) { throw 'Expected exactly one matching upstream tag' }
$tag=($refs[0] -split 'refs/tags/')[1]
if ($tag -notmatch '^\d+\.\d+\.\d+-t[a-f0-9]+-g[a-f0-9]+$') { throw 'Unexpected tag' }
$dir=Join-Path $root ".rebuild/$Version-$([Guid]::NewGuid().ToString('N').Substring(0,8))"
git -c core.autocrlf=false clone -q --depth 1 --branch $tag $repo $dir
if ($LASTEXITCODE) { throw 'Clone failed' }
Push-Location $dir
try {
  git apply --check "$PSScriptRoot/interface.patch"
  if ($LASTEXITCODE) { throw 'Review UI conflicts before building' }
  git apply "$PSScriptRoot/interface.patch"
  if ($LASTEXITCODE) { throw 'Patch failed' }
  New-Item -ItemType Directory -Force android/src/main/assets | Out-Null
  foreach ($p in @('android/src/main/res/layout','android/src/main/res/xml/pulse_widget.xml','android/src/main/res/xml/mesh_update_paths.xml','android/src/main/res/drawable/pulse_panel.xml','android/src/main/res/drawable/pulse_button.xml','android/src/main/assets/kyant','android/src/main/java/com/tailscale/ipn/ui/view/PhoneDashboard.kt','android/src/main/java/com/tailscale/ipn/ui/dashboard','android/src/test/kotlin/com/tailscale/ipn/ui/TrafficTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/SessionJournalTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/TrafficOverviewTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/UpdateTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/UpdateDownloadTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/ClientUpdateModelTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/MeshStyleTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/NavOpticsTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/TagGroupsTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/TagGroupSourceTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/NotificationPrivacyTest.kt','android/src/screenshotTest','android/src/screenshotTestDebug','android/src/main/res/values/dashboard.xml','android/src/main/res/values/roles.xml','android/src/main/res/values/mesh_link_test.xml','android/src/main/res/values/mesh_network_diagnostics.xml','android/src/test/kotlin/com/tailscale/ipn/ui/NetworkDiagnosticTest.kt','android/src/main/res/values/mesh_groups.xml','android/src/main/res/values/mesh_feature_guide.xml','android/src/main/res/values/mesh_peer_alerts.xml','android/src/test/kotlin/com/tailscale/ipn/ui/DeviceAlertsTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/MDMConfiguredPresentationTest.kt','android/src/test/kotlin/com/tailscale/ipn/ui/StartupPolicyTest.kt','android/src/main/res/values/mesh_startup.xml','zh')) {
    Copy-Item -LiteralPath (Join-Path $root $p) -Destination $p -Recurse
  }
  # Android built-in locale selection: copy maintained packs file by file (no nested folders).
  python (Join-Path $PSScriptRoot 'check_locales.py') --overlay (Join-Path $root 'android/src/main/res') 'android/src/main/res'
  if ($LASTEXITCODE) { throw 'Locale overlay failed' }
  # Brand artwork is an independent overlay, including assets that already exist upstream.
  # Copy exact files so a future upstream icon redesign cannot silently leak into the fork.
  $brand=@(
    'android/src/main/res/drawable/ic_launcher_foreground.xml',
    'android/src/main/res/drawable/ic_launcher_mono.xml',
    'android/src/main/res/drawable/ic_notification.xml',
    'android/src/main/res/drawable/ic_notification_disabled.xml',
    'android/src/main/res/drawable/mesh_notice_connected.xml',
    'android/src/main/res/drawable/mesh_notice_disconnected.xml',
    'android/src/main/res/drawable-nodpi/mesh_notice_badge.webp',
    'android/src/main/ic_launcher-playstore.png',
    'android/src/main/res/drawable/ic_tile.xml',
    'android/src/main/res/values/ic_launcher_background.xml',
    'android/src/main/res/mipmap-anydpi-v26/ic_launcher.xml',
    'android/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml',
    'android/src/main/res/drawable-xhdpi/tv_banner.png',
    'android/src/main/res/drawable/mesh_splash_mark.xml',
    'android/src/main/res/drawable/mesh_splash_animated.xml',
    'android/src/main/res/animator/mesh_splash_appear.xml',
    'android/src/main/res/values/mesh_splash_colors.xml',
    'android/src/main/res/values-night/mesh_splash_colors.xml',
    'android/src/main/res/values/splash.xml',
    'android/src/main/res/values-v31/splash.xml'
  )
  foreach ($dpi in @('mdpi','hdpi','xhdpi','xxhdpi','xxxhdpi')) {
    foreach ($name in @('ic_launcher','ic_launcher_round')) {
      $brand += "android/src/main/res/mipmap-$dpi/$name.webp"
    }
  }
  foreach ($p in $brand) {
    New-Item -ItemType Directory -Force (Split-Path $p) | Out-Null
    Copy-Item -LiteralPath (Join-Path $root $p) -Destination $p -Force
  }
  $versions=ConvertFrom-StringData (Get-Content zh/version.properties -Raw)
  (Get-Content zh/version.properties) -replace '^CORE_VERSION=.*$',"CORE_VERSION=$Version" | Set-Content zh/version.properties -Encoding ascii
  Copy-Item LICENSE android/src/main/assets/Tailscale-LICENSE.txt
  python zh/check.py
  if ($LASTEXITCODE) { throw 'Review translations' }
  Write-Host "Source ready at $dir"
  if ($CheckOnly) { return }
  $sdkProps=ConvertFrom-StringData (Get-Content android/gradle.properties -Raw)
  $platform=($sdkProps.androidCompileSdkPackage -split ';')[-1]
  $tools=Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
  curl.exe -fLsS --retry 3 "https://pkgs.tailscale.com/stable/tailscale-android-universal-$Version.apk" -o upstream.apk
  if ($LASTEXITCODE) {throw 'Official download failed'}
  $signature=& "$tools/apksigner.bat" verify --print-certs upstream.apk
  if ($LASTEXITCODE -or !($signature -match '^Signer #1 certificate SHA-256 digest: 5cdb295551bfe1a087fed6acda07141c6c929fa7c29bd273a7092813acc434bf$')) {throw 'Check official signing identity'}
  $info=& "$tools/aapt.exe" dump badging upstream.apk
  if ($LASTEXITCODE -or $info[0] -notlike "package: name='com.tailscale.ipn' *versionName='$tag'*") {throw 'Unexpected package or version'}

  $env:GOBIN=Join-Path $dir '.tools'
  $env:Path="$env:GOBIN;$env:Path"
  go install golang.org/x/mobile/cmd/gobind
  if ($LASTEXITCODE) {throw 'gobind build failed'}
  python zh/native.py $platform
  if ($LASTEXITCODE) {throw 'Native component check failed'}
  & .\android\gradlew.bat -p android assembleRelease testDebugUnitTest --max-workers=4
  if ($LASTEXITCODE) {throw 'Build failed'}
  & .\zh\sign.ps1 $versions.CLIENT_VERSION
  Write-Host "Signed APK in $dir"
} finally { Pop-Location }
