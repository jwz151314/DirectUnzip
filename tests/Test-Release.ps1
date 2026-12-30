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
# Digests from the original Termux 7zip 26.06 and libc++ 30 packages.
$expected = @{
    aarch64 = @('76aa37eab757afc41e3ddc2eb9b40ddd42975b675516443bf9c83c75b4f2ebc7','05bef9d3901910c3ff8ab450b03bc8b28383d363a2290f2f7b9aed7331ea6ff7')
    arm = @('be84a82a9b1563dfe6f381932a147d095d8e33342af3102d984a70d2f3da2f3f','38331a1efcb446eb1a0db440a8db8f41fa4fb698d15c061ab8c491426531c2c0')
    i686 = @('016d26bd8bf078b26d6cc150f2a49b8c24d78660266fee3c3d848c2b13b3e971','610038ed52a64e9f050ad7dce363c123cca2237542353afd8930c8d5629b47e7')
    x86_64 = @('e9e0e07a581bae110ed1221eee5f6c52c5fa6c4dffb4e025d84f065fb75dc53a','39faf2d59346e65a18980f207794fab2f1faff8a8de3f087b8319a181fa16fbd')
}
foreach ($arch in $expected.Keys) {
    $index = 0
    foreach ($library in 'libdirectunzip7z.so','libc++_shared.so') {
        $path = Join-Path $engine "android-binaries/$arch/$library"
        if ((Get-FileHash -LiteralPath $path).Hash -ne $expected[$arch][$index]) {
            throw "Unexpected Android component: $arch/$library"
        }
        $index++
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
