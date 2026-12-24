param(
    [Parameter(Mandatory)][string]$JdkDir,
    [Parameter(Mandatory)][string]$PlatformJar,
    [Parameter(Mandatory)][string]$BuildToolsDir,
    [Parameter(Mandatory)][string]$ArchiveEngineKit,
    [Parameter(Mandatory)][string]$Output,
    [string]$SigningDirectory
)

$ErrorActionPreference = 'Stop'
$workspace = Split-Path $PSScriptRoot -Parent
$signing = if ($SigningDirectory) { (Resolve-Path -LiteralPath $SigningDirectory).ProviderPath } else { Join-Path $workspace '.android-signing' }
$keyStore = Join-Path $signing 'directunzip.p12'
$protectedPassword = Join-Path $signing 'password.dpapi'
$temp = Join-Path ([IO.Path]::GetTempPath()) ('directunzip-apk-' + [Guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($temp) > $null
$oldJava = $env:JAVA_HOME
try {
    $env:JAVA_HOME = (Resolve-Path -LiteralPath $JdkDir).ProviderPath
    $tools = (Resolve-Path -LiteralPath $BuildToolsDir).ProviderPath
    $androidJar = (Resolve-Path -LiteralPath $PlatformJar).ProviderPath
    $kit = (Resolve-Path -LiteralPath $ArchiveEngineKit).ProviderPath
    $classes = Join-Path $temp 'classes'
    $dex = Join-Path $temp 'dex'
    [IO.Directory]::CreateDirectory($classes) > $null
    [IO.Directory]::CreateDirectory($dex) > $null

    $sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Recurse -Filter '*.java')
    $sourceFiles = @($sources | ForEach-Object FullName)
    & (Join-Path $env:JAVA_HOME 'bin/javac.exe') -encoding UTF-8 --release 8 -classpath $androidJar -d $classes @sourceFiles
    if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }

    $jar = Join-Path $temp 'app.jar'
    & (Join-Path $env:JAVA_HOME 'bin/jar.exe') -cf $jar -C $classes .
    if ($LASTEXITCODE -ne 0) { throw 'Java class packaging failed.' }
    & (Join-Path $tools 'd8.bat') --release --min-api 26 --lib $androidJar --output $dex $jar
    if ($LASTEXITCODE -ne 0) { throw 'DEX generation failed.' }

    $compiled = Join-Path $temp 'resources.zip'
    $unsigned = Join-Path $temp 'unsigned.apk'
    $aligned = Join-Path $temp 'aligned.apk'
    $signed = Join-Path $temp 'signed.apk'
    $resources = Join-Path $temp 'res'
    $assets = Join-Path $temp 'assets'
    $libraries = Join-Path $temp 'lib'
    $manifest = Join-Path $temp 'AndroidManifest.xml'
    [IO.Directory]::CreateDirectory($assets) > $null
    Copy-Item -LiteralPath (Join-Path $workspace 'save-formats.txt') -Destination $assets
    & "$workspace/build/Prepare-Scenes.ps1"
    Copy-Item -LiteralPath "$workspace/scenes.txt" -Destination $assets
    foreach ($i in 0..6) { Copy-Item -LiteralPath "$workspace/.cache/illustrations/$i.jpg" -Destination "$assets/scene$i.jpg" }
    Copy-Item -LiteralPath (Join-Path $kit 'notices/ArchiveEngineSources.zip') -Destination $assets
    $architectures = @{ 'arm64-v8a' = 'aarch64'; 'armeabi-v7a' = 'arm'; x86 = 'i686'; 'x86_64' = 'x86_64' }
    foreach ($abi in $architectures.Keys) {
        $target = Join-Path $libraries $abi
        [IO.Directory]::CreateDirectory($target) > $null
        $folder = Join-Path $kit ('android-binaries/' + $architectures[$abi])
        foreach ($name in @('libdirectunzip7z.so', 'libc++_shared.so')) {
            Copy-Item -LiteralPath (Join-Path $folder $name) -Destination $target
        }
    }
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'res') -Destination $resources -Recurse
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'AndroidManifest.xml') -Destination $manifest
    & (Join-Path $tools 'aapt2.exe') compile --dir $resources -o $compiled
    if ($LASTEXITCODE -ne 0) { throw 'Android resource compilation failed.' }
    & (Join-Path $tools 'aapt2.exe') link -I $androidJar --manifest $manifest -A $assets -o $unsigned $compiled
    if ($LASTEXITCODE -ne 0) { throw 'Android resource linking failed.' }
    & (Join-Path $env:JAVA_HOME 'bin/jar.exe') -uf $unsigned -C $dex classes.dex
    if ($LASTEXITCODE -ne 0) { throw 'APK packaging failed.' }
    & (Join-Path $env:JAVA_HOME 'bin/jar.exe') -uf $unsigned -C $temp lib
    if ($LASTEXITCODE -ne 0) { throw 'APK engine packaging failed.' }
    & (Join-Path $tools 'zipalign.exe') -p -f 4 $unsigned $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }

    if ((Test-Path -LiteralPath $keyStore) -ne (Test-Path -LiteralPath $protectedPassword)) {
        throw 'The Android signing key and its Windows-protected password must be restored together.'
    }
    if (!(Test-Path -LiteralPath $keyStore)) {
        if ($SigningDirectory) { throw 'No signing key in provided directory.' }
        [IO.Directory]::CreateDirectory($signing) > $null
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $bytes = New-Object byte[] 32; $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:DIRECTUNZIP_ANDROID_SIGNPASS = [Convert]::ToBase64String($bytes)
        $newStore = Join-Path $temp 'new-key.p12'
        $keyArgs = @('-genkeypair','-keystore',$newStore,'-storetype','PKCS12','-alias','directunzip',
            '-storepass:env','DIRECTUNZIP_ANDROID_SIGNPASS','-keyalg','RSA','-keysize','3072',
            '-validity','10000','-dname','CN=DirectUnzip')
        & (Join-Path $env:JAVA_HOME 'bin/keytool.exe') @keyArgs
        if ($LASTEXITCODE -ne 0) { throw 'Android signing key generation failed.' }
        $secure = ConvertTo-SecureString $env:DIRECTUNZIP_ANDROID_SIGNPASS -AsPlainText -Force
        $secure | ConvertFrom-SecureString | Set-Content -LiteralPath $protectedPassword -Encoding ASCII
        Move-Item -LiteralPath $newStore -Destination $keyStore
    } else {
        $secure = Get-Content -LiteralPath $protectedPassword | ConvertTo-SecureString
        $local = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
        try { $env:DIRECTUNZIP_ANDROID_SIGNPASS = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($local) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($local) }
    }

    $signArgs = @('sign','--ks',$keyStore,'--ks-key-alias','directunzip','--ks-pass',
        'env:DIRECTUNZIP_ANDROID_SIGNPASS','--v4-signing-enabled','false','--out',$signed,$aligned)
    & (Join-Path $tools 'apksigner.bat') @signArgs
    if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
    & (Join-Path $tools 'apksigner.bat') verify --verbose $signed
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    Copy-Item -LiteralPath $signed -Destination $Output
} finally {
    Remove-Item Env:DIRECTUNZIP_ANDROID_SIGNPASS -ErrorAction SilentlyContinue
    $env:JAVA_HOME = $oldJava
    $root = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
    $resolved = Get-Item -LiteralPath (Resolve-Path -LiteralPath $temp).ProviderPath -Force
    if ($resolved.Parent.FullName -eq $root -and $resolved.Name.StartsWith('directunzip-apk-') -and
        -not ($resolved.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $resolved.FullName -Recurse -Force
    }
}
