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
if ($title -cne '直读解压 · 公用版') { throw 'Expected the Windows public edition.' }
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
    if ($form.Text -cne '直读解压 · 公用版' -or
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
    if ($android.GetEntry('assets/password-server.conf')) { throw 'APK contains the private configuration asset.' }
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
    if ($manifest -match 'android.permission.INTERNET') { throw 'Public APK requests network access.' }
} finally { Remove-Item -LiteralPath $tempApk -Force }

'Public offline clients verified.'
