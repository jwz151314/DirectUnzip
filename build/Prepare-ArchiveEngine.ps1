param(
    [Parameter(Mandatory)][string]$Destination,
    [string]$InstallerExtractor = '7z.exe'
)

$ErrorActionPreference = 'Stop'
$Destination = [IO.Path]::GetFullPath($Destination)
[IO.Directory]::CreateDirectory($Destination) > $null
$release = 'https://github.com/ip7z/7zip/releases/download/26.06'
$packages = 'https://packages.termux.dev/apt/termux-main/pool/main'

function Receive-ArchiveAsset([string]$Url, [string]$Hash) {
    $path = Join-Path $Destination ([Uri]::new($Url).Segments[-1])
    Write-Host "Checking $([IO.Path]::GetFileName($path))"
    if (!(Test-Path -LiteralPath $path) -or (Get-FileHash -LiteralPath $path).Hash -ne $Hash) {
        & curl.exe --fail --silent --show-error --location --max-time 90 -o $path $Url
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $path).Hash -ne $Hash) {
            throw "Archive component did not match its published digest: $Url"
        }
    }
    return $path
}

# Extract each layer explicitly. Windows Server tar can hang when reading these ar packages.
function Expand-EngineFile([string]$Archive, [string]$Folder, [string[]]$Members, [string]$Mode = 'e') {
    Write-Host "Extracting $([IO.Path]::GetFileName($Archive))"
    & $InstallerExtractor $Mode -y "-o$Folder" $Archive @Members | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Failed to extract $Archive" }
}

function Expand-TermuxMember([string]$Package, [string]$Member, [string]$Target) {
    $scratch = Join-Path $Destination ([IO.Path]::GetFileNameWithoutExtension($Package))
    Expand-EngineFile $Package $scratch 'data.tar.xz'
    Expand-EngineFile "$scratch/data.tar.xz" $scratch 'data.tar'
    Expand-EngineFile "$scratch/data.tar" $scratch ".\data\data\com.termux\files\usr\$Member"
    Copy-Item -LiteralPath (Join-Path $scratch (Split-Path $Member -Leaf)) -Destination $Target -Force
}

$win64 = Receive-ArchiveAsset "$release/7z2606-x64.exe" '9b697f65ecc2d9b0152f5ee96d72dde522a7827690349d9307935dacf40f42ec'
$win32 = Receive-ArchiveAsset "$release/7z2606.exe" '5e38f80c3752de43887e7a99ad10668c14bf64dcc929a636510b54616ea7dec7'
foreach ($component in @(@($win64, 'windows'), @($win32, 'windows-x86'))) {
    $target = Join-Path $Destination $component[1]
    [IO.Directory]::CreateDirectory($target) > $null
    Write-Host "Extracting $($component[1]) with $InstallerExtractor"
    & $InstallerExtractor x -y "-o$target" $component[0] '7z.exe' '7z.dll' 'License.txt' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Unable to extract official Windows installer components.' }
    foreach ($name in @('7z.exe','7z.dll','License.txt')) {
        if (!(Test-Path -LiteralPath (Join-Path $target $name) -PathType Leaf)) { throw "Missing Windows engine file: $name" }
    }
}

$android = @(
    @('aarch64','9410005c7d7b626061ed4c1668f7e5b27c7a7b510d2dcd44bb41bf1e6ad5d021','53d0b84a7ba7459024257cb94d5b136fe13ef858567f65a8064b35950799f2ca'),
    @('arm','344db6d0e75bc8bc769f2cac49a0b697d20029fba4d03a32577b93d41c78439e','5d4e4dfea77402c0b3ee05b6cb4c73108bb69cc149e2d3a73d4ec6ee6919fd16'),
    @('x86_64','fcd1a3b3e2082f29a888eca86c98b3bd170fdd6d4400a0dbf47cbb8e9ec1c630','c9bcd9a8067a19c9c0e4893a72d314a2e37d6b67ce8dd05c67b9bbacad044b4f'),
    @('i686','70eab7601039c8e0bc6f6803ea4cc515838a9b4c079f2d577a05b78e6de4c46f','99eaa2dc9b0c106c7626775905922d76102e07a1a537df04c2ac790557fe31c8')
)
# Termux rotates out old packages. Use the same binaries from the pinned public
# APK when the original pair of verified .deb files isn't in the local cache.
$abis = @{ aarch64='arm64-v8a'; arm='armeabi-v7a'; i686='x86'; x86_64='x86_64' }
$previous = $null
foreach ($component in $android) {
    $arch = $component[0]
    $target = Join-Path $Destination "android-binaries/$arch"
    [IO.Directory]::CreateDirectory($target) > $null
    if (!(Test-Path -LiteralPath "$Destination/7zip_26.06_${arch}.deb") -or
        !(Test-Path -LiteralPath "$Destination/libc++_30_${arch}.deb")) {
        if (!$previous) {
            $url = 'https://github.com/jwz151314/DirectUnzip/releases/download/v2.1.0/DirectUnzip-2.1.0-android.apk'
            $previous = Receive-ArchiveAsset $url '3d931934ae987951568e9fda17f21d94d83454e3477551bf7e0511b0913509ab'
        }
        $apk = [IO.Compression.ZipFile]::OpenRead($previous)
        try {
            foreach ($library in 'libdirectunzip7z.so','libc++_shared.so') {
                $entry = $apk.GetEntry("lib/$($abis[$arch])/$library")
                if (!$entry -or !$entry.Length) { throw "Missing Android library: $arch/$library" }
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $target $library), $true)
            }
        } finally { $apk.Dispose() }
        continue
    }
    $engine = Receive-ArchiveAsset "$packages/7/7zip/7zip_26.06_${arch}.deb" $component[1]
    $runtime = Receive-ArchiveAsset "$packages/libc/libc++/libc++_30_${arch}.deb" $component[2]
    Expand-TermuxMember $engine 'bin\7zz' (Join-Path $target 'libdirectunzip7z.so')
    Expand-TermuxMember $runtime 'lib\libc++_shared.so' (Join-Path $target 'libc++_shared.so')
}

$source = Receive-ArchiveAsset "$release/7z2606-src.tar.xz" 'a4e374c8f864f51df48c2cfd0e1413ec3b2ea030deae852d6a655402ebb61ac4'
$notices = Join-Path $Destination 'notices'
$sources = Join-Path $notices ('source-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($sources) > $null
Copy-Item -LiteralPath $source -Destination $sources -Force
Expand-EngineFile $source $Destination '7z2606-src.tar'
Expand-EngineFile "$Destination/7z2606-src.tar" $sources @('DOC/copying.txt','DOC/License.txt','DOC/unRarLicense.txt') 'x'
$licenseRoot = Join-Path (Split-Path $PSScriptRoot -Parent) 'licenses'
foreach ($file in Get-ChildItem -File -LiteralPath $licenseRoot) {
    Copy-Item -LiteralPath $file.FullName -Destination $sources -Force
}
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'ArchiveEngineNotice.txt') -Destination $sources -Force
$noticeZip = Join-Path $notices 'ArchiveEngineSources.zip'
Compress-Archive -Path (Join-Path $sources '*') -DestinationPath $noticeZip -Force
Write-Output "Archive engine kit ready: $Destination"
