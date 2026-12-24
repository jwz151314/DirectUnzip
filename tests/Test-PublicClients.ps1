param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$AndroidApk,
    [Parameter(Mandatory)][string]$BuildToolsDir
)

$ErrorActionPreference = 'Stop'
$exe = (Resolve-Path -LiteralPath $WindowsExe).ProviderPath
$apk = (Resolve-Path -LiteralPath $AndroidApk).ProviderPath
$windows = [Reflection.Assembly]::LoadFrom($exe)
$title = @($windows.GetCustomAttributes([Reflection.AssemblyTitleAttribute], $false))[0].Title
if ($title -cne '解读') { throw 'Unexpected Windows application name.' }
$artwork = $windows.GetManifestResourceStream('DirectUnzip.jiedu.png')
if (!$artwork) { throw 'Windows banner icon is missing.' }
try {
    $expected = Get-FileHash (Join-Path $PSScriptRoot '../android/res/drawable-nodpi/jiedu.png')
    if ((Get-FileHash -InputStream $artwork).Hash -ne $expected.Hash) { throw 'Banner artwork differs between clients.' }
} finally { $artwork.Dispose() }
$night=$windows.GetManifestResourceStream('DirectUnzip.night.png')
if(!$night){throw 'Missing Windows night artwork'}
try {
    $expectedNight=Get-FileHash (Join-Path $PSScriptRoot '../android/res/drawable-nodpi/night.png')
    if((Get-FileHash -InputStream $night).Hash -ne $expectedNight.Hash){throw 'Night artwork does not match source'}
} finally {$night.Dispose()}
# Verify the packaged icons, including the small taskbar and large Explorer sizes.
$ico = [IO.File]::ReadAllBytes((Join-Path $PSScriptRoot '../windows/DirectUnzip.ico'))
$exeBytes = [Text.Encoding]::Latin1.GetString([IO.File]::ReadAllBytes($exe))
$widths = for ($i = 0; $i -lt [BitConverter]::ToUInt16($ico, 4); $i++) {
    $entry = 6 + 16 * $i
    $size = [BitConverter]::ToInt32($ico, $entry + 8)
    $offset = [BitConverter]::ToInt32($ico, $entry + 12)
    if ($size -le 0 -or !$exeBytes.Contains([Text.Encoding]::Latin1.GetString($ico, $offset, $size))) {
        throw 'Windows executable is missing an icon image.'
    }
    if ($ico[$entry]) { $ico[$entry] } else { 256 }
}
foreach ($width in 16,32,48,256) {
    if ($width -notin $widths) { throw "Missing Windows icon size: $width" }
}
foreach ($type in @('RemotePasswordLibrary', 'LanPasswordLibrary', 'SharedCodeStore')) {
    if ($null -ne $windows.GetType("DirectUnzip.$type", $false)) { throw "Unexpected Windows sharing type: $type" }
}
if ($windows.GetManifestResourceNames() -contains 'DirectUnzip.PasswordServer') {
    throw 'Windows public artifact contains the private configuration resource.'
}

$shell = Join-Path $env:WINDIR 'System32\WindowsPowerShell\v1.0\powershell.exe'
$inspectForm = @'
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
$bundle = [Reflection.Assembly]::LoadFrom($env:DIRECTUNZIP_PUBLIC_PREVIEW_EXE)
$formType = $bundle.GetType('DirectUnzip.MainForm', $true)
$flags = [Reflection.BindingFlags]'Instance,NonPublic'
$constructor = $formType.GetConstructor($flags, $null, [type[]]@([string]), $null)
$form = $constructor.Invoke([object[]]::new(1))
function Get-Buttons($control) {
    if ($control -is [System.Windows.Forms.Button]) { $control.Text }
    foreach ($child in $control.Controls) { Get-Buttons $child }
}
try {
    $buttons = @(Get-Buttons $form)
    if ($form.Text -cne '解读' -or
        $buttons -cnotcontains '解压' -or $buttons -cnotcontains '封装成视频…' -or
        $buttons -match '寻找解压码|分享解压码|分享系列码') {
        throw 'Unexpected Windows public controls.'
    }
} finally { $form.Dispose() }
'@
$command = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($inspectForm))
$originalPreviewPath = $env:DIRECTUNZIP_PUBLIC_PREVIEW_EXE
try {
    $env:DIRECTUNZIP_PUBLIC_PREVIEW_EXE = $exe
    & $shell -NoProfile -NonInteractive -STA -EncodedCommand $command
    if ($LASTEXITCODE -ne 0) { throw 'Unable to verify the Windows public controls.' }
} finally {
    $env:DIRECTUNZIP_PUBLIC_PREVIEW_EXE = $originalPreviewPath
}

$android = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    $entries=Get-Content "$PSScriptRoot/../scenes.txt"
    foreach ($index in 0..6) {
        $expected=$entries[$index].Split(' ')[1]
        foreach ($image in $windows.GetManifestResourceStream("DirectUnzip.scene$index.jpg"),$android.GetEntry("assets/scene$index.jpg").Open()) {
            try {if ((Get-FileHash -InputStream $image).Hash -ne $expected){throw 'Background not verified'}} finally {$image.Dispose()}
        }
    }
    if ($android.GetEntry('assets/password-server.conf')) { throw 'APK contains the private configuration asset.' }
    if (!($android.Entries.FullName -match '^res/drawable[^/]*/jiedu\.png$')) {
        throw 'APK is missing the launcher artwork.'
    }
    if (!($android.Entries.FullName -match '^res/drawable[^/]*/night\.png$')) {throw 'Missing Android night artwork'}
    $entry = $android.GetEntry('classes.dex')
    if (!$entry) { throw 'APK is missing its application code.' }
    $input = $entry.Open()
    try {
        $bytes = [IO.MemoryStream]::new()
        try {
            $input.CopyTo($bytes)
            $dex = [Text.Encoding]::UTF8.GetString($bytes.ToArray())
        } finally { $bytes.Dispose() }
    } finally { $input.Dispose() }
    foreach ($marker in @('Lcn/directunzip/mobile/CodeLibrary;', 'v1/codes/', 'v1/series',
            'password-server.conf', '寻找解压码', '分享系列码')) {
        if ($dex.Contains($marker)) { throw "Unexpected Android sharing marker: $marker" }
    }
} finally { $android.Dispose() }

$tempApk = [IO.Path]::GetTempFileName()
try {
    [IO.File]::Copy($apk, $tempApk, $true)
    $aapt2 = Join-Path $BuildToolsDir 'aapt2.exe'
    $manifest = @(& $aapt2 dump badging $tempApk)
    if ($LASTEXITCODE -ne 0) { throw 'Unable to read Android public manifest.' }
    if (@($manifest -match "^package: name='cn.directunzip.publicapp'").Count -ne 1 -or
        @($manifest -match "^launchable-activity: name='cn.directunzip.mobile.MainActivity'").Count -ne 1) {
        throw 'Public APK is missing its independent package or launcher.'
    }
    if (!($manifest -match "^application-label:'解读'") -or
        !($manifest -match "^application-icon-160:'res/drawable/ic_launcher.xml'")) {
        throw 'Unexpected Android launcher name or icon.'
    }
    foreach ($permission in 'INTERNET','POST_NOTIFICATIONS','FOREGROUND_SERVICE','FOREGROUND_SERVICE_DATA_SYNC','FOREGROUND_SERVICE_SPECIAL_USE','PACKAGE_USAGE_STATS') {
        if (!($manifest -match "android.permission.$permission'")) {throw "Missing notification permission $permission"}
    }
} finally { Remove-Item -LiteralPath $tempApk -Force }

'Public clients and optional gallery assets verified.'
