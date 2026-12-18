#requires -Version 7.2
param(
    [string]$JdkDir = $env:JAVA_HOME,
    [string]$SdkDir = $env:ANDROID_HOME,
    [string]$PlatformJar,
    [string]$BuildToolsDir,
    [string]$InstallerExtractor = '7z.exe',
    [string]$SigningDirectory,
    [switch]$Test,
    [switch]$WindowsOnly
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if (!$IsWindows) { throw 'Run in PowerShell 7 on Windows.' }
if ($WindowsOnly -and $Test) { throw 'The full test suite requires both clients.' }
if (!$WindowsOnly) {
    if (!$JdkDir) { throw 'Set JAVA_HOME to a JDK 17 directory.' }
    if (!$PlatformJar) { $PlatformJar = Join-Path $SdkDir 'platforms/android-35/android.jar' }
    if (!$BuildToolsDir) { $BuildToolsDir = Join-Path $SdkDir 'build-tools/35.0.0' }
    foreach ($p in @($PlatformJar,(Join-Path $BuildToolsDir 'aapt2.exe'),(Join-Path $JdkDir 'bin/javac.exe'))) {
        if (!(Test-Path -LiteralPath $p -PathType Leaf)) { throw "Missing Android build component: $p" }
    }
}

$engine = Join-Path $root '.cache/engine'
$folder = Join-Path $root 'dist/公用版'
[IO.Directory]::CreateDirectory($folder) > $null
$exe = Join-Path $folder '直读解压-公用版.exe'
$apk = Join-Path $folder '直读解压-公用版.apk'
& "$root/build/Prepare-ArchiveEngine.ps1" -Destination $engine -InstallerExtractor $InstallerExtractor
& "$root/build-windows.ps1" -ArchiveEngineKit $engine -Output $exe
$artifacts = @($exe)
if (!$WindowsOnly) {
    $options = @{JdkDir=$JdkDir; PlatformJar=$PlatformJar; BuildToolsDir=$BuildToolsDir; ArchiveEngineKit=$engine
        Output=$apk; SigningDirectory=$SigningDirectory }
    & "$root/android/build.ps1" @options
    $artifacts += $apk
}
if ($Test) {
    & "$root/tests/Test-Release.ps1" -JdkDir $JdkDir -BuildToolsDir $BuildToolsDir
}
$lines = foreach ($artifact in $artifacts) {
    '{0}  {1}' -f (Get-FileHash -LiteralPath $artifact).Hash.ToLowerInvariant(), (Split-Path $artifact -Leaf)
}
$lines | Set-Content -Encoding utf8 (Join-Path $folder 'SHA256SUMS.txt')
$lines
