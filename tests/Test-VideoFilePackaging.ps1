param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$JdkDir,
    [string]$NestedFixtureDir
)

$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
$testDir = Join-Path $tempRoot ('directunzip-video-test-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($testDir) > $null

function Invoke-VideoMethod($Method, [object[]]$Arguments) {
    $native = [object[]]::new($Arguments.Count)
    for ($index = 0; $index -lt $Arguments.Count; $index++) {
        $native[$index] = $Arguments[$index].PSObject.BaseObject
    }
    $Method.Invoke($null, $native)
}

function Assert-VideoRejected($Method, $Path, $Code, $Token) {
    try { $null = Invoke-VideoMethod $Method @($Path, $Code, $Token) }
    catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.InnerException -is [IO.IOException] -or
            $_.Exception.InnerException -is [IO.InvalidDataException]) { return }
        throw
    }
    throw "Verification accepted invalid data or a wrong code: $Path"
}

try {
    $windows = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
    $flags = [Reflection.BindingFlags]'Static,NonPublic'
    $create = $windows.GetType('DirectUnzip.EncryptedVideoWriter', $true).GetMethod('Create', $flags)
    $extract = $windows.GetType('DirectUnzip.ArchiveReader', $true).GetMethod('Extract', $flags)
    $batch = $windows.GetType('DirectUnzip.ArchiveReader', $true).GetMethod('ExtractBatchItem', $flags)
    $verify = $windows.GetType('DirectUnzip.ArchiveReader', $true).GetMethod('VerifyVideo', $flags)
    $code = 'directunzip-file-packaging-test'
    $progress = [Progress[int]]::new()
    $cancel = [Threading.CancellationToken]::None

    # Minimal MP4 metadata used only as a packaging fixture.
    $cover = Join-Path $testDir 'cover.mp4'
    [IO.File]::WriteAllBytes($cover, [Convert]::FromHexString(
        '000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400'))
    $names = @('测试 文档.txt', '安装包.apk', '空文件', '旧格式.zip')
    [IO.File]::WriteAllText((Join-Path $testDir $names[0]), '正常文件 Test text')
    $payload = [byte[]]::new(120000)
    [Random]::new(27).NextBytes($payload)
    [IO.File]::WriteAllBytes((Join-Path $testDir $names[1]), $payload)
    [IO.File]::WriteAllBytes((Join-Path $testDir $names[2]), [byte[]]::new(0))
    $zip = [IO.Compression.ZipFile]::Open((Join-Path $testDir $names[3]), 'Create')
    try { $null = $zip.CreateEntry('fixture.txt') } finally { $zip.Dispose() }

    $folderName = '资料.合集'
    $folder = Join-Path $testDir $folderName
    $nested = Join-Path $folder '子目录'
    [IO.Directory]::CreateDirectory($nested) > $null
    [IO.Directory]::CreateDirectory((Join-Path $folder '空目录/下一层')) > $null
    [IO.File]::WriteAllText((Join-Path $folder '同名.txt'), 'Root file')
    [IO.File]::WriteAllText((Join-Path $nested '同名.txt'), 'Nested file')
    [IO.File]::WriteAllBytes((Join-Path $nested '零字节.bin'), [byte[]]::new(0))
    # More than two full batches, mixed lengths and non-ASCII filenames.
    foreach ($index in 0..32) {
        $count = @(0,1,15,16,17,8193,65535,65536,65537,131073)[$index % 10]
        $small = [byte[]]::new($count)
        [Random]::new(101+$index).NextBytes($small)
        [IO.File]::WriteAllBytes((Join-Path $nested "条目-$index.dat"),$small)
    }
    $windowsFolderVideo = Join-Path $folder 'windows-folder.mp4'
    Invoke-VideoMethod $create @($folder, $cover, $windowsFolderVideo, $code, $progress, $cancel)
    Move-Item -LiteralPath $windowsFolderVideo -Destination (Join-Path $testDir 'windows-folder.mp4')

    for ($index = 0; $index -lt $names.Count; $index++) {
        $source = Join-Path $testDir $names[$index]
        $output = Join-Path $testDir "windows-$index.mp4"
        Invoke-VideoMethod $create @($source, $cover, $output, $code, $progress, $cancel)
    }

    # Compare the Windows provider against the original .NET format for each ZIP strength.
    $provider=$windows.GetType('DirectUnzip.ZipEntryKeys',$true)
    $private=[Reflection.BindingFlags]'Instance,NonPublic'
    foreach ($width in 16,24,32) {
        $salt=[byte[]]::new($width/2)
        [Random]::new(57).NextBytes($salt)
        $text='兼容性テスト🌙'
        $reference=[Security.Cryptography.Rfc2898DeriveBytes]::new($text,$salt,1000)
        $actual=$provider.GetConstructors($private)[0].Invoke(@($text,$salt,[int]$width))
        try {
            foreach ($n in $width,$width,2) {
                $expected=$reference.GetBytes($n)
                $part=$provider.GetMethod('GetBytes',$private).Invoke($actual,@([int]$n))
                if ([Convert]::ToHexString($expected) -cne [Convert]::ToHexString($part)) {throw 'ZIP provider mismatch'}
            }
        } finally {$reference.Dispose();$actual.Dispose()}
    }
    Invoke-VideoMethod $create @((Join-Path $testDir $names[0]),$cover,(Join-Path $testDir 'unicode.mp4'),$text,$progress,$cancel)
    $encrypted = Join-Path $testDir 'windows-0.mp4'
    $verified = Invoke-VideoMethod $verify @($encrypted, $code, $cancel)
    $fields = [Reflection.BindingFlags]'Instance,NonPublic'
    $items = $verified.GetType().GetField('Items', $fields).GetValue($verified)
    if ($items.Count -ne 1) { throw 'Verification returned the wrong number of entries.' }
    $offset = $items[0].GetType().GetField('DataOffset', $fields).GetValue($items[0])
    $keyBytes = $items[0].GetType().GetField('KeyBytes', $fields).GetValue($items[0])
    $corrupt = Join-Path $testDir 'corrupt.mp4'
    $bytes = [IO.File]::ReadAllBytes($encrypted)
    $index = [int]($offset + $keyBytes / 2 + 2)
    $bytes[$index] = $bytes[$index] -bxor 1
    [IO.File]::WriteAllBytes($corrupt, $bytes)
    Assert-VideoRejected $verify $encrypted 'wrong code' $cancel
    Assert-VideoRejected $verify $corrupt $code $cancel
    Assert-VideoRejected $verify (Join-Path $testDir $names[3]) $code $cancel
    $folderVerified = Invoke-VideoMethod $verify @((Join-Path $testDir 'windows-folder.mp4'), $code, $cancel)
    if (!$folderVerified) { throw 'Verification did not accept a folder package.' }
    'Windows verified file and folder packages and rejected wrong codes and damaged data.'

    $batchDestination = Join-Path $testDir 'batch'
    [IO.Directory]::CreateDirectory($batchDestination) > $null
    if (Invoke-VideoMethod $batch @($encrypted, $batchDestination, '', $progress, $cancel)) {
        throw 'An encrypted batch entry was not deferred.'
    }
    if (@(Get-ChildItem -LiteralPath $batchDestination -Force).Count -ne 0) {
        throw 'A deferred entry created an output directory.'
    }
    $plain = Join-Path $testDir $names[3]
    $first = Invoke-VideoMethod $batch @($plain, $batchDestination, '', $progress, $cancel)
    $second = Invoke-VideoMethod $batch @($plain, $batchDestination, '', $progress, $cancel)
    $resumed = Invoke-VideoMethod $batch @($encrypted, $batchDestination, $code, $progress, $cancel)
    if (!$first -or !$second -or $first -ceq $second -or
        !(Test-Path -LiteralPath (Join-Path $resumed $names[0]) -PathType Leaf)) {
        throw 'Batch extraction did not publish distinct directories or resume a deferred entry.'
    }
    'Batch mode deferred an encrypted entry and extracted the remaining entries into separate folders.'

    $createMany = $windows.GetType('DirectUnzip.EncryptedVideoWriter', $true).GetMethod('CreateMany', $flags)
    $selectedExtract = $windows.GetType('DirectUnzip.ArchiveReader', $true).GetMethod('ExtractWithOptions', $flags)
    $optionsType = $windows.GetType('DirectUnzip.ExtractionOptions', $true)
    $options = [Activator]::CreateInstance($optionsType, $true)
    $multi = Join-Path $testDir 'combined.mp4'
    $inputs = [string[]]@((Join-Path $testDir $names[0]), (Join-Path $testDir $names[1]))
    Invoke-VideoMethod $createMany @($inputs, $cover, $multi, $code, $progress, $cancel)
    $selected = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $null = $selected.Add($names[0])
    $optionsType.GetField('Selection', $fields).SetValue($options, $selected)
    $subset = Invoke-VideoMethod $selectedExtract @($multi, $testDir, $code, $progress, $cancel, $false, $options)
    if (@(Get-ChildItem -LiteralPath $subset).Count -ne 1 -or
        (Get-FileHash -LiteralPath (Join-Path $subset $names[0])).Hash -cne (Get-FileHash -LiteralPath $inputs[0]).Hash) {
        throw 'Windows selective extraction did not preserve exactly the requested file.'
    }
    $outer = Join-Path $testDir 'Nested.zip'
    $container = [IO.Compression.ZipFile]::Open($outer, 'Create')
    try {
        $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($container, $plain, 'Nested/inner.zip')
        $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($container, $encrypted, 'Nested/locked.mp4')
    } finally { $container.Dispose() }
    $options = [Activator]::CreateInstance($optionsType, $true)
    $optionsType.GetField('ExpandNested', $fields).SetValue($options, $true)
    $expanded = Invoke-VideoMethod $selectedExtract @($outer, $testDir, '', $progress, $cancel, $false, $options)
    if (!(Test-Path -LiteralPath (Join-Path $expanded 'inner/fixture.txt')) -or
        !(Test-Path -LiteralPath (Join-Path $expanded 'inner.zip')) -or
        !(Test-Path -LiteralPath (Join-Path $expanded 'locked.mp4')) -or
        (Test-Path -LiteralPath (Join-Path $expanded 'Nested')) -or
        $optionsType.GetField('Expanded', $fields).GetValue($options) -ne 1 -or
        $optionsType.GetField('Skipped', $fields).GetValue($options) -ne 1) { throw 'Nested extraction or smart root failed.' }
    $default = Invoke-VideoMethod $extract @($outer, $testDir, '', $progress, $cancel)
    if ((Test-Path -LiteralPath (Join-Path $default 'inner')) -or $default -ceq $expanded) {
        throw 'Default extraction expanded inner archives or reused an existing folder.'
    }
    'Windows combined multiple sources, selected a subset, merged matching roots and expanded eligible inner archives.'

    # Put a different-code sibling first so skipping it must not interrupt the five-layer chain.
    $source = Join-Path $testDir 'payload.txt'
    [IO.File]::WriteAllText($source, '多层封装 round trip')
    $previous = $source
    for ($layer = 1; $layer -le 4; $layer++) {
        $next = Join-Path $testDir "L$layer.mp4"
        Invoke-VideoMethod $create @($previous, $cover, $next, $code, $progress, $cancel)
        $previous = $next
    }
    $other = Join-Path $testDir 'Other.mp4'
    Invoke-VideoMethod $create @($source, $cover, $other, 'different-code', $progress, $cancel)
    $top = Join-Path $testDir 'L5.mp4'
    $inputs = [string[]]@($other, $previous)
    Invoke-VideoMethod $createMany @($inputs, $cover, $top, $code, $progress, $cancel)
    $options = [Activator]::CreateInstance($optionsType, $true)
    $optionsType.GetField('ExpandNested', $fields).SetValue($options, $true)
    $result = Invoke-VideoMethod $selectedExtract @($top, $testDir, $code, $progress, $cancel, $false, $options)
    $deep = Join-Path $result 'L4/L3/L2/L1/payload.txt'
    if ((Get-FileHash -LiteralPath $deep).Hash -cne (Get-FileHash -LiteralPath $source).Hash -or
        (Get-FileHash -LiteralPath (Join-Path $result 'Other.mp4')).Hash -cne (Get-FileHash -LiteralPath $other).Hash -or
        !(Test-Path -LiteralPath (Join-Path $result 'L4.mp4')) -or
        @(Get-ChildItem -LiteralPath $result -Force).Count -ne 3 -or
        $optionsType.GetField('Expanded', $fields).GetValue($options) -ne 4 -or
        $optionsType.GetField('Skipped', $fields).GetValue($options) -ne 1 -or
        $optionsType.GetField('DifferentCode', $fields).GetValue($options) -ne 1) {
        throw 'Nested video extraction failed to reuse the supplied code or isolate the different-code sibling.'
    }
    $single = Invoke-VideoMethod $extract @($top, $testDir, $code, $progress, $cancel)
    if (@(Get-ChildItem -LiteralPath $single -Force).Count -ne 2 -or (Test-Path -LiteralPath (Join-Path $single 'L4'))) {
        throw 'Nested videos were expanded without opting in.'
    }
    if ($NestedFixtureDir) {
        [IO.Directory]::CreateDirectory($NestedFixtureDir) > $null
        Copy-Item -LiteralPath $source,$top,$other -Destination $NestedFixtureDir
    }
    'Windows restored five video layers with one code and preserved a different-code sibling.'

    $android = Join-Path $project 'android/src/cn/directunzip/mobile'
    & (Join-Path $JdkDir 'bin/javac.exe') -encoding UTF-8 -d $testDir `
        (Join-Path $android 'ArchiveEngine.java') `
        (Join-Path $android 'VideoEngine.java') (Join-Path $PSScriptRoot 'VideoFilePackagingSmoke.java')
    if ($LASTEXITCODE -ne 0) { throw 'Unable to compile Android packaging test.' }
    # The Windows JDK 17 launcher can replace Chinese arguments on non-Chinese systems.
    $fixtureArgs = @($testDir, $code, $folderName) + $names
    $fixtureArgs | Set-Content -LiteralPath "$testDir/packaging-args.txt" -Encoding utf8NoBOM
    & (Join-Path $JdkDir 'bin/java.exe') -cp $testDir cn.directunzip.mobile.VideoFilePackagingSmoke $testDir
    if ($LASTEXITCODE -ne 0) { throw 'Android packaging test failed.' }

    for ($index = 0; $index -lt $names.Count; $index++) {
        $package = Join-Path $testDir "android-$index.mp4"
        $fileResult = Invoke-VideoMethod $extract @($package, $testDir, $code, $progress, $cancel)
        $source = Join-Path $testDir $names[$index]
        $restored = Join-Path $fileResult $names[$index]
        if ((Get-FileHash -LiteralPath $source).Hash -cne (Get-FileHash -LiteralPath $restored).Hash) {
            throw 'Android-to-Windows file contents changed.'
        }
    }
    'Windows restored every Android-generated file with its original name and bytes.'

    $androidFolderVideo = Join-Path $testDir 'android-folder.mp4'
    $result = Invoke-VideoMethod $extract @($androidFolderVideo, $testDir, $code, $progress, $cancel)
    $restoredFolder = Join-Path $result $folderName
    $originalEntries = @(Get-ChildItem -LiteralPath $folder -Recurse | Sort-Object FullName)
    $restoredEntries = @(Get-ChildItem -LiteralPath $restoredFolder -Recurse | Sort-Object FullName)
    if ($originalEntries.Count -ne $restoredEntries.Count) { throw 'Folder entry count changed.' }
    foreach ($entry in $originalEntries) {
        $relative = [IO.Path]::GetRelativePath($folder, $entry.FullName)
        $restored = Join-Path $restoredFolder $relative
        if ($entry.PSIsContainer) {
            if (-not (Test-Path -LiteralPath $restored -PathType Container)) { throw "Missing directory: $relative" }
        } else {
            if ((Get-FileHash -LiteralPath $entry.FullName).Hash -cne (Get-FileHash -LiteralPath $restored).Hash) {
                throw "Changed folder file: $relative"
            }
        }
    }
    'Windows restored the Android-generated directory tree, including nested empty directories and original file bytes.'
} finally {
    $resolved = Get-Item -LiteralPath $testDir -Force
    if ($resolved.Parent.FullName -eq $tempRoot -and $resolved.Name -match '^directunzip-video-test-[0-9a-f]{32}$' -and
        -not ($resolved.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $resolved.FullName -Recurse -Force
    }
}
