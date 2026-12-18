#requires -Version 7.2
param(
    [Parameter(Mandatory)][string]$JdkDir,
    [Parameter(Mandatory)][string]$BuildToolsDir
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$dist = Join-Path $project 'dist'
$engine = Join-Path $project '.cache/engine'
$exe = Join-Path $dist '公用版/直读解压-公用版.exe'
$apk = Join-Path $dist '公用版/直读解压-公用版.apk'
& "$PSScriptRoot/Test-OfflineSource.ps1"
& "$PSScriptRoot/Test-PublicClients.ps1" -WindowsExe $exe -AndroidApk $apk -BuildToolsDir $BuildToolsDir
& "$PSScriptRoot/Test-VideoFilePackaging.ps1" -WindowsExe $exe -JdkDir $JdkDir
& "$PSScriptRoot/Test-PublicTransfers.ps1" -WindowsExe $exe -JdkDir $JdkDir
& "$PSScriptRoot/Test-NativeArchives.ps1" -WindowsExe $exe -JdkDir $JdkDir -ArchiveEngineKit $engine
$env:DIRECTUNZIP_TEST_RELEASE = $dist
$env:DIRECTUNZIP_LAYOUT_TEST = Join-Path $PSScriptRoot 'Test-DesktopLayout.ps1'
$call = @'
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
& ([ScriptBlock]::Create([IO.File]::ReadAllText($env:DIRECTUNZIP_LAYOUT_TEST))) -ReleaseRoot $env:DIRECTUNZIP_TEST_RELEASE
'@
$encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($call))
& "$env:WINDIR/System32/WindowsPowerShell/v1.0/powershell.exe" -NoProfile -NonInteractive -STA -EncodedCommand $encoded
if ($LASTEXITCODE) { throw 'Desktop layout test failed.' }
