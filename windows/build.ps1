[CmdletBinding()]
param([switch]$Test,[switch]$Pack,[string]$Go="go")
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$framework=Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$csc=Join-Path $framework 'csc.exe'
if(!(Test-Path -LiteralPath $csc)){throw '.NET Framework 4.8.1 x64 compiler required.'}
$ndp=Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\NET Framework Setup\NDP\v4\Full'
if($ndp.Release -lt 533320){throw '.NET Framework 4.8.1 required.'}
$metadata=Join-Path $env:WINDIR 'System32\WinMetadata'
$runtime=Join-Path $env:WINDIR 'Microsoft.NET\assembly\GAC_MSIL\System.Runtime\v4.0_4.0.0.0__b03f5f7f11d50a3a\System.Runtime.dll'
$refs=@('System.dll','System.Core.dll','System.Drawing.dll','System.Windows.Forms.dll','System.Web.Extensions.dll','System.Security.dll','System.ServiceProcess.dll','System.Xaml.dll','System.Runtime.WindowsRuntime.dll','WPF\WindowsBase.dll','WPF\PresentationCore.dll','WPF\PresentationFramework.dll','WPF\UIAutomationTypes.dll','WPF\UIAutomationClient.dll') | ForEach-Object {Join-Path $framework $_}
$refs+=@($runtime,(Join-Path $metadata 'Windows.Foundation.winmd'),(Join-Path $metadata 'Windows.System.winmd'))
foreach($r in $refs){if(!(Test-Path -LiteralPath $r)){throw "Required Windows component absent: $([IO.Path]::GetFileName($r))"}}
New-Item -ItemType Directory -Force -Path build | Out-Null
Push-Location -LiteralPath session-bridge
try {
    $env:GOMAXPROCS='2'
    if($Test){ & $Go test -mod=readonly -p=1 ./...; if($LASTEXITCODE){throw 'Bridge tests failed.'}}
    & $Go build -mod=readonly -trimpath -p=1 -ldflags '-s -w' -o ..\build\MeshShine.Session.exe .
    if($LASTEXITCODE){throw 'Bridge build failed.'}
} finally {Pop-Location}
(Get-FileHash -LiteralPath build\MeshShine.Session.exe -Algorithm SHA256).Hash | Set-Content -Encoding ascii build\session.sha256
$source=@((Get-ChildItem -LiteralPath src -Filter *.cs -File | Sort-Object Name).FullName)
$arg=@('/nologo','/langversion:5','/platform:x64','/optimize+','/warn:4','/utf8output')+($refs|ForEach-Object{"/reference:$_"})+@('/resource:build\session.sha256,MeshShine.session.sha256','/resource:..\metadata\en-US\images\icon.png,MeshShine.logo.png','/win32icon:assets\MeshShine.ico','/win32manifest:assets\app.manifest')
& $csc @arg /target:winexe /main:MeshShine.WindowsClient.Entry /out:build\MeshShine.Windows.exe @source
if($LASTEXITCODE -ne 0){throw 'Windows build failed.'}
if($Test){
    $tests=@((Get-ChildItem -LiteralPath tests -Filter *.cs -File | Sort-Object Name).FullName)
    & $csc @arg /target:exe /main:MeshShine.WindowsClient.TestEntry /out:build\MeshShine.Windows.Tests.exe @source @tests
    if($LASTEXITCODE -ne 0){throw 'Windows test build failed.'}
    & .\build\MeshShine.Windows.Tests.exe
    if($LASTEXITCODE -ne 0){throw 'Windows tests failed.'}
}
if($Pack){
    $archive=Join-Path $PSScriptRoot 'build\MeshShine-Windows-0.4.0-local-x64.zip'
    if(Test-Path -LiteralPath $archive){throw 'Archive already exists; preserve existing package or remove it explicitly.'}
    Compress-Archive -LiteralPath @((Join-Path $PSScriptRoot 'build\MeshShine.Windows.exe'),(Join-Path $PSScriptRoot 'build\MeshShine.Session.exe'),(Join-Path $PSScriptRoot 'THIRD-PARTY-NOTICES.txt'),(Join-Path $PSScriptRoot 'PORTABLE.txt'),(Join-Path (Split-Path -Parent $PSScriptRoot) 'LICENSE')) -DestinationPath $archive
    Get-FileHash -LiteralPath $archive -Algorithm SHA256
}
