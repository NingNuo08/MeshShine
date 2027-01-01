[CmdletBinding()]
param([string]$OutputDirectory)
$ErrorActionPreference='Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
# Fixture-only harness: no Go invocation, installed Tailscale, actual tailnet or user-data access.
$framework=Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$csc=Join-Path $framework 'csc.exe'
$metadata=Join-Path $env:WINDIR 'System32\WinMetadata'
$runtime=Join-Path $env:WINDIR 'Microsoft.NET\assembly\GAC_MSIL\System.Runtime\v4.0_4.0.0.0__b03f5f7f11d50a3a\System.Runtime.dll'
$refs=@('System.dll','System.Core.dll','System.Drawing.dll','System.Windows.Forms.dll','System.Web.Extensions.dll','System.Security.dll','System.ServiceProcess.dll','System.Xaml.dll','System.Runtime.WindowsRuntime.dll','WPF\WindowsBase.dll','WPF\PresentationCore.dll','WPF\PresentationFramework.dll','WPF\UIAutomationTypes.dll','WPF\UIAutomationClient.dll')|ForEach-Object {Join-Path $framework $_}
$refs+=@($runtime,(Join-Path $metadata 'Windows.Foundation.winmd'),(Join-Path $metadata 'Windows.System.winmd'))
if([String]::IsNullOrWhiteSpace($OutputDirectory)){$OutputDirectory=Join-Path $PSScriptRoot 'build\visual-prototype'}
$dest=(New-Item -ItemType Directory -Force -Path $OutputDirectory).FullName
# Never use this intentionally synthetic checksum in a distributable executable.
('0'*64)|Set-Content -Encoding ascii (Join-Path $dest 'fixture.sha256')
$source=@((Get-ChildItem 'windows/src' -Filter '*.cs' -File|Sort-Object Name).FullName)
$tests=@((Get-ChildItem 'windows/tests' -Filter '*.cs' -File|Sort-Object Name).FullName)
$args=@('/nologo','/langversion:5','/platform:x64','/optimize+','/warn:4','/utf8output')+($refs|ForEach-Object{"/reference:$_"})+@("/resource:$dest\fixture.sha256,MeshShine.session.sha256","/resource:$((Resolve-Path 'metadata/en-US/images/icon.png').Path),MeshShine.logo.png","/win32icon:$((Resolve-Path 'windows/assets/MeshShine.ico').Path)","/win32manifest:$((Resolve-Path 'windows/assets/app.manifest').Path)")
& $csc @args /target:exe /main:MeshShine.WindowsClient.VisualPrototypeEntry "/out:$dest\VisualPrototype.Tests.exe" @source @tests
if($LASTEXITCODE){exit $LASTEXITCODE}
& "$dest\VisualPrototype.Tests.exe" "$dest\screenshots"
exit $LASTEXITCODE
