#requires -Version 7.2
param(
    [Parameter(Mandatory)][string]$JdkDir,
    [Parameter(Mandatory)][string]$BuildToolsDir
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$dist = Join-Path $project 'dist'
$engine = Join-Path $project '.cache/engine'
$exe = Join-Path $dist '公用版/解读.exe'
$apk = Join-Path $dist '公用版/解读.apk'
# Both installable clients must actually contain the same rules as this source tree.
$rules = [IO.File]::ReadAllText((Join-Path $project 'save-formats.txt'))
$package = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    $app = [Reflection.Assembly]::LoadFrom($exe)
    foreach ($stream in $app.GetManifestResourceStream('DirectUnzip.SaveFormats'),$package.GetEntry('assets/save-formats.txt').Open()) {
        $reader = [IO.StreamReader]::new($stream)
        try { if ($reader.ReadToEnd() -cne $rules) {throw 'Packaged save formats differ from source'} }
        finally { $reader.Dispose() }
    }
} finally { $package.Dispose() }
'Windows and Android embedded save formats match.'
$notices = [IO.Compression.ZipFile]::OpenRead((Join-Path $engine 'notices/ArchiveEngineSources.zip'))
try {
    foreach ($file in 'DOC/copying.txt','DOC/License.txt','DOC/unRarLicense.txt','7z2606-src.tar.xz') {
        if ($notices.Entries.FullName.Replace('\','/') -cnotcontains $file) { throw "Missing engine notice: $file" }
    }
} finally { $notices.Dispose() }
foreach ($arch in 'aarch64','arm','i686','x86_64') {
    foreach ($library in 'libdirectunzip7z.so','libc++_shared.so') {
        $path = Join-Path $engine "android-binaries/$arch/$library"
        if (!(Test-Path -LiteralPath $path -PathType Leaf) -or (Get-Item -LiteralPath $path).Length -eq 0) {
            throw "Missing extracted Android component: $arch/$library"
        }
    }
}
& "$PSScriptRoot/Test-OfflineSource.ps1"
& "$PSScriptRoot/Test-PublicClients.ps1" -WindowsExe $exe -AndroidApk $apk -BuildToolsDir $BuildToolsDir
& "$PSScriptRoot/Test-VideoFilePackaging.ps1" -WindowsExe $exe -JdkDir $JdkDir
& "$PSScriptRoot/Test-TaskTools.ps1" -WindowsExe $exe -JdkDir $JdkDir
& "$PSScriptRoot/Test-GameTools.ps1" -WindowsExe $exe -JdkDir $JdkDir
& "$PSScriptRoot/Test-ExtractionModes.ps1" -WindowsExe $exe -JdkDir $JdkDir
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
