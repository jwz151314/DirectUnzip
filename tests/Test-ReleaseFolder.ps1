#requires -Version 7.2
param(
    [Parameter(Mandatory)][string]$Folder,
    [Parameter(Mandatory)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version,
    [Parameter(Mandatory)][string]$BuildToolsDir,
    [ValidatePattern('^\d+\.\d+\.\d+$')][string]$AndroidVersion = $Version
)
$ErrorActionPreference='Stop'
$base="DirectUnzip-$Version"
$exe="$base-windows.exe"
$apk="DirectUnzip-$AndroidVersion-android.apk"
$source="$base-source.zip"
$manifest=Get-Content -LiteralPath (Join-Path $Folder 'SHA256SUMS.txt') -Encoding utf8
if($manifest.Count -ne 3){throw 'Expected checksums for exactly three downloads'}
foreach($name in $exe,$apk,$source){
    $digest=(Get-FileHash -LiteralPath (Join-Path $Folder $name) -Algorithm SHA256).Hash.ToLowerInvariant()
    if($manifest -cnotcontains "$digest  $name"){throw "Wrong or missing SHA-256 for $name"}
}
$windows=[Reflection.AssemblyName]::GetAssemblyName((Resolve-Path -LiteralPath (Join-Path $Folder $exe)).Path)
if($windows.Version.ToString() -ne "$Version.0"){throw 'Unexpected Windows version'}
$package=Join-Path $Folder $apk
$info=& "$BuildToolsDir/aapt2.exe" dump badging $package
if($LASTEXITCODE -or !$info[0].StartsWith("package: name='cn.directunzip.publicapp' ") -or !$info[0].Contains("versionName='$AndroidVersion'")){
    throw 'Wrong Android edition or version'
}
& "$BuildToolsDir/apksigner.bat" verify $package
if($LASTEXITCODE){throw 'Invalid APK signature'}
$zip=[IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath (Join-Path $Folder $source)).Path)
try {
    foreach($path in 'LICENSE','THIRD_PARTY.md','README.md','build.ps1','windows/MainForm.cs','android/AndroidManifest.xml','tests/Test-Release.ps1'){
        if(!$zip.GetEntry("DirectUnzip/$path")){throw "Missing source file: $path"}
    }
    foreach($entry in $zip.Entries){
        if(!$entry.FullName.StartsWith('DirectUnzip/') -or $entry.FullName -match '[/\\](\.\.|\.git|server|\.android-signing|\.env|\.cache|dist|私用版)([/\\]|$)|\.(p12|pem|jks|key|keystore|dpapi|conf|exe|apk|part|du2)$'){
            throw "Unexpected release entry: $($entry.FullName)"
        }
    }
} finally { $zip.Dispose() }
"Verified Windows $Version and Android $AndroidVersion release checksums, client versions, APK signature and source layout."
