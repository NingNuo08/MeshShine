# Local, synthetic loopback only. The production receiver has no loopback or skip-auth option.
param([string]$Go='go',[string]$Java='java',[string]$Kotlinc='kotlinc')
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$src=Join-Path $root 'android/src/main/java/com/tailscale/ipn/ui/dashboard/linktest'
$out=Join-Path $root 'link-test/integration/build'
[void][IO.Directory]::CreateDirectory($out)
$jar=Join-Path $out 'interop.jar'
$files=@((Join-Path $src 'LinkProtocol.kt'),(Join-Path $src 'LinkRunner.kt'),(Join-Path $PSScriptRoot 'Interop.kt'))
$env:MESH_LINK_JAVA=(Get-Command $Java -ErrorAction Stop).Source
$env:GOTOOLCHAIN='local'; $env:GOWORK='off'
if (Get-Command $Kotlinc -ErrorAction SilentlyContinue) {
    & $Kotlinc @files -include-runtime -d $jar
    $env:MESH_LINK_JAVA_CP=$jar
} else {
    # Use the Kotlin compiler already cached by an offline Android build; do not fetch new dependencies.
    $cache=if ($env:GRADLE_USER_HOME){$env:GRADLE_USER_HOME}else{Join-Path $HOME '.gradle'}
    $repo=Join-Path $cache 'caches/modules-2/files-2.1'
    function J($group,$name,$v) {
       $p=Get-ChildItem -LiteralPath (Join-Path $repo "$group/$name/$v") -Recurse -File -Filter "$name-$v.jar" | Select-Object -First 1
       if(!$p){throw "Missing cached $name $v; install kotlinc or build the Android app first"}; return $p.FullName
    }
    $v=((Select-String -Path (Join-Path $root 'android/gradle/libs.versions.toml') -Pattern '^kotlin\s*=\s*"([^"]+)"').Matches[0].Groups[1].Value)
    $stdlib=J 'org.jetbrains.kotlin' 'kotlin-stdlib' $v
    $cp=@($stdlib)
    foreach($n in @('kotlin-compiler-embeddable','kotlin-build-tools-api','kotlin-script-runtime','kotlin-daemon-embeddable')){$cp+=J 'org.jetbrains.kotlin' $n $v}
    $cp+=J 'org.jetbrains.kotlinx' 'kotlinx-coroutines-core-jvm' '1.8.0'
    $cp+=J 'org.jetbrains.kotlin' 'kotlin-reflect' '1.6.10'
    $cp+=J 'org.jetbrains' 'annotations' '13.0'
    & $Java -cp ($cp -join [IO.Path]::PathSeparator) org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $stdlib -jvm-target 17 -d $jar @files
    $env:MESH_LINK_JAVA_CP=($jar,$stdlib) -join [IO.Path]::PathSeparator
}
if($LASTEXITCODE){throw 'Kotlin compile failed'}
Push-Location (Join-Path $root 'link-test/receiver')
try { & $Go test -count=1 -v ./...; if($LASTEXITCODE){throw 'Go / JVM interop tests failed'} } finally {Pop-Location}
