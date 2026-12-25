param(
    [Parameter(Mandatory)][string]$ArchiveEngineKit,
    [Parameter(Mandatory)][string]$Output
)

$ErrorActionPreference = 'Stop'
$compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'windows') -Filter '*.cs')
$kit = (Resolve-Path -LiteralPath $ArchiveEngineKit).ProviderPath
$resources = @(
    "/resource:$(Join-Path $PSScriptRoot 'save-formats.txt'),DirectUnzip.SaveFormats"
    "/resource:$(Join-Path $PSScriptRoot 'android/res/drawable-nodpi/night.png'),DirectUnzip.night.png"
    "/resource:$(Join-Path $PSScriptRoot 'android/res/drawable-nodpi/jiedu.png'),DirectUnzip.jiedu.png"
    "/resource:$(Join-Path $kit 'windows/7z.exe'),DirectUnzip.Engine.x64.7z.exe"
    "/resource:$(Join-Path $kit 'windows/7z.dll'),DirectUnzip.Engine.x64.7z.dll"
    "/resource:$(Join-Path $kit 'windows-x86/7z.exe'),DirectUnzip.Engine.x86.7z.exe"
    "/resource:$(Join-Path $kit 'windows-x86/7z.dll'),DirectUnzip.Engine.x86.7z.dll"
    "/resource:$(Join-Path $kit 'notices/ArchiveEngineSources.zip'),DirectUnzip.Engine.SourceAndLicenses.zip"
)
& "$PSScriptRoot/build/Prepare-Scenes.ps1"
$resources+="/resource:$PSScriptRoot/scenes.txt,DirectUnzip.scenes"
foreach($i in 0..6){ $resources+="/resource:$PSScriptRoot/.cache/illustrations/$i.jpg,DirectUnzip.scene$i.jpg" }
    $sourceFiles = @($sources | ForEach-Object FullName)
    & $compiler /nologo /target:winexe "/win32icon:$(Join-Path $PSScriptRoot 'windows/DirectUnzip.ico')" /optimize+ /platform:anycpu /codepage:65001 "/out:$Output" `
        "/reference:$(Split-Path $compiler)/WPF/PresentationCore.dll" "/reference:$(Split-Path $compiler)/WPF/WindowsBase.dll" /reference:System.Xaml.dll /reference:System.Security.dll /reference:System.Drawing.dll /reference:System.Windows.Forms.dll /reference:System.IO.Compression.dll `
        @resources @sourceFiles
    if ($LASTEXITCODE -ne 0) { throw 'Windows compilation failed.' }
