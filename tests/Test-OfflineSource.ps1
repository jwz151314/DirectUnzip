$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$runtime = @(Get-ChildItem -LiteralPath "$root/windows","$root/android" -File -Recurse |
    Where-Object { $_.Extension -in '.cs','.java','.xml','.ps1' })
$pattern = 'android.permission.INTERNET|https?://(?!schemas.android.com)|System.Net\.|java.net\.|password-server|CodeLibrary|PasswordLibrary|SharedCodeStore|PUBLIC_BUILD|ServerConfig'
$found = $runtime | Select-String -Pattern $pattern
if ($found) { throw "Unexpected network or non-public code in $($found[0].Path)" }
if ($runtime | Where-Object Extension -in '.cs','.java','.xml' | Select-String -SimpleMatch '公用版') {
    throw 'Client UI should not show the edition label.'
}
[xml]$manifest = Get-Content -LiteralPath "$root/android/AndroidManifest.xml" -Raw -Encoding utf8
$services = @($manifest.manifest.application.service)
if ($services.Count -ne 2 -or ($services | Where-Object { $_.exported -ne 'false' })) {throw 'Unexpected exported service'}
$timer = $services | Where-Object name -EQ 'cn.directunzip.mobile.PlayService'
if ($timer.foregroundServiceType -ne 'specialUse' -or $timer.property.name -ne 'android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE') {
    throw 'Missing game timer service declaration'
}
$service = $services | Where-Object name -EQ 'cn.directunzip.mobile.TransferService'
if ($service.name -ne 'cn.directunzip.mobile.TransferService' -or $service.exported -ne 'false' -or
    $service.foregroundServiceType -ne 'dataSync') {throw 'Unexpected Android foreground service declaration'}
if ($manifest.manifest.application.label -cne '解读') { throw 'Unexpected Android launcher name.' }
$native = $runtime | Where-Object { $_.BaseName -eq 'NativeArchiveReader' }
if ($native.Count -ne 2 -or ($native | Select-String -SimpleMatch '"-p"')) { throw 'Check native archive password transport.' }
foreach ($path in @('LICENSE','README.md','SECURITY.md','licenses/DOC/unRarLicense.txt','licenses/LLVM-libcxx-LICENSE.txt')) {
    if (!(Test-Path -LiteralPath (Join-Path $root $path))) { throw "Missing release file: $path" }
}
$readme = Get-Content -LiteralPath (Join-Path $root 'README.md') -Encoding utf8 -Raw
$intro = ($readme -split '\r?\n')[2]
if ($intro -cne 'Windows 和 Android 上的离线解压工具。可解压MP4内嵌的压缩包，可以预览、选择和解压 ZIP、ZIP64、单卷 RAR、7z，也可以把文件或文件夹加密后封装到 MP4。所有处理都在本机完成，Android 应用不申请网络权限。') {
    throw 'README introduction must match the public project description.'
}
$notices = [regex]::Match($readme, '(?ms)^## 注意事项\r?\n(.+?)(?=^## |\z)').Groups[1].Value
foreach ($topic in 'ZIP64','转码','解压码','存储空间','未知文件') {
    if (!$notices.Contains($topic)) { throw "Missing README usage note: $topic" }
}
# This also runs in extracted source archives without a .git directory.
if (Test-Path -LiteralPath (Join-Path $root '.git')) {
    $files = @(git -C $root -c core.quotepath=false ls-files --cached --others --exclude-standard)
    if ($LASTEXITCODE) { throw 'Unable to inspect repository.' }
    if ($files -match '(?i)(^|/)(server|\.android-signing|\.env|\.cache|dist)/|\.(p12|pem|jks|key|dpapi|conf|exe|apk|part|du2)$') {
        throw 'Non-source material found in the release tree.'
    }
}
'Offline source boundary and licensing files verified.'
