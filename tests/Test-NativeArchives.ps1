param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$JdkDir,
    [Parameter(Mandatory)][string]$ArchiveEngineKit
)

$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
$work = Join-Path $tempRoot ('directunzip-archive-test-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($work) > $null

function Invoke-ArchiveMethod($Method, [object[]]$Arguments) {
    $native = [object[]]::new($Arguments.Count)
    for ($index = 0; $index -lt $Arguments.Count; $index++) {
        if ($null -ne $Arguments[$index]) { $native[$index] = $Arguments[$index].PSObject.BaseObject }
    }
    return ,($Method.Invoke($null, $native))
}

try {
    # Small published libarchive v3.8.1 test fixtures, distributed under its BSD terms.
    # https://github.com/libarchive/libarchive/tree/v3.8.1/libarchive/test
    $fixtures = @{
        'plain-rar5.rar' = 'UmFyIRoHAQAzkrXlCgEFBgAFAQGAgAA4MAZjLAIDC50ABJ0ApIMCtEOglYAAAQ5oZWxsb3dvcmxkLnR4dAoDE34Oq1tW6Q4aaGVsbG8gbGliYXJjaGl2ZSB0ZXN0IHN1aXRlIQodd1ZRAwUEAA=='
        'encrypted-rar4.rar' = 'UmFyIRoHAM+QcwAADQAAAAAAAABd/HQkhC8AIAAAABAAAAADXIatpqVMMUMdMwcAtIEAAGZvby50eHRPA7zZ1hZM30VAGpKSiN8VK46ez3C5QOjJR+bO1r9E4rg1qJzoZTcBB0V0JIQvACAAAAAQAAAAA77ikM2mTDFDHTMHALSBAABiYXIudHh0TwO82dYWTN9wdHpIiYgPZlt95Qa5ch6oJVX4yjcBo+308RTzI2TRocQ9ewBABwA='
        'headers-rar4.rar' = 'UmFyIRoHAM6Zc4AADQAAAAAAAADjLqtkp1x2jIRHQgDLysyfF2eRlxtxdgRzM7EaQ58bHnY/jQkFSsCaKbOiKstQBMBOSByi1fLAk0uZr4k8cUynzjcrVOE1V6w+SLWCMjUAx+uKt3QJcE1M4y6rZKdcdoyqlt/wYnpuaKU6kwceLDrjja8yEJwG/PkSpHIUMXE+DS78M5CkOS0EgiRDqN6E9yW/KIE3XLBqo8MI4oMHjXmjgiM8EReLj4NdANFmTjWFp+Muq2SnXHaMqmfUrzaWd0hrFE2d9SLu+g=='
    }
    foreach ($name in $fixtures.Keys) {
        [IO.File]::WriteAllBytes((Join-Path $work $name), [Convert]::FromBase64String($fixtures[$name]))
    }
    # Generated from the test text with RARLAB 7.23 in RAR5 header-encryption mode.
    [IO.File]::WriteAllBytes((Join-Path $work 'headers-rar5.rar'), [Convert]::FromBase64String(
        'UmFyIRoHAQAytlikIQQAAAEPOiupFqJyb7PjAXEjY8M3yXmTs1DMIFaJzuWyYaTQcfK5SQqU1hM/r8+Hf/qAcPm+SL/kn/jLhRseysZYeYZ9yaiCMdG2NerYGNjvx7esLZBwkVP8Uidsf0WU/dG/VyXd8Qp4fYtTTzRTU/zKvau9tdB2mm3/fXCYtjrklvKm34VRTq2sQI5te76oNT2QSbbcbV8/EKcoFKwOna1OGAX8K7HXZVI6IpOUjsXVIqVwufH4Vw46nqc8zVDonuHo/mizjJQXgxZsk6//lWBLvBUjDM4L5hMTlaQg2TNAYem4e+68akmSoZXDL+0OMtzbrG/Fr4S6Dr9wEvJtfmKG'))
    $input = Join-Path $work '包'
    [IO.Directory]::CreateDirectory((Join-Path $input '空目录')) > $null
    [IO.File]::WriteAllText((Join-Path $input '示例 [1].txt'), "7z integration fixture`n")
    $engine = Join-Path $ArchiveEngineKit 'windows/7z.exe'
    $password = '测试 code 123'
    Push-Location $work
    try {
        & $engine a -t7z -bso0 plain.7z '包'
        if ($LASTEXITCODE -ne 0) { throw 'Unable to create plain 7z fixture.' }
        & $engine a -t7z -bso0 -mhe=on "-p$password" encrypted.7z '包'
        if ($LASTEXITCODE -ne 0) { throw 'Unable to create encrypted 7z fixture.' }
    } finally { Pop-Location }

    $windows = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
    $methods = [Reflection.BindingFlags]'Static,NonPublic'
    $fields = [Reflection.BindingFlags]'Instance,NonPublic'
    $reader = $windows.GetType('DirectUnzip.ArchiveReader', $true)
    $inspect = $reader.GetMethod('Inspect', $methods)
    $extract = $reader.GetMethod('Extract', $methods)
    $cancel = [Threading.CancellationToken]::None
    $progress = [Progress[int]]::new()
    # Two stored members spanning their volume boundary: "hello volumes!" in demo.txt.
    [IO.File]::WriteAllBytes("$work/demo.part1.rar",[Convert]::FromHexString('526172211a07005a6e7311010d0000000000000073297402802800070000000e0000000254ed573f00002150143008002000000064656d6f2e74787468656c6c6f207661d77b01000700'))
    [IO.File]::WriteAllBytes("$work/demo.part2.rar",[Convert]::FromHexString('526172211a0700197a7311000d00000000000000e3ba7401802800070000000e000000024661863e00002150143008002000000064656d6f2e7478746f6c756d65732104b07b00000700'))
    [IO.File]::WriteAllBytes("$work/demo.z01",[Convert]::FromHexString('504b0708504b0304140000000000000021504661863e0e0000000e0000000800000064656d6f2e74787468656c6c6f2076'))
    [IO.File]::WriteAllBytes("$work/demo.zip",[Convert]::FromHexString('6f6c756d657321504b01021400140000000000000021504661863e0e0000000e00000008000000000000000000000000000400000064656d6f2e747874504b0506010001000100010036000000070000000000'))
    [IO.File]::WriteAllText("$work/demo.txt",'hello volumes!')
    foreach ($kind in 'zip','7z') {
        & $engine a "-t$kind" -v80b -bso0 "$work/pieces.$kind" "$work/demo.txt"
        if ($LASTEXITCODE) {throw 'Unable to create numbered volumes'}
    }
    $group = $windows.GetType('DirectUnzip.VolumeSet',$true).GetMethod('Group',$methods)
    $inputs = [string[]]@("$work/demo.z01","$work/demo.zip","$work/demo.part2.rar","$work/demo.part1.rar","$work/plain.7z")
    $grouped = Invoke-ArchiveMethod $group @($inputs,$cancel)
    if ($grouped.Count -ne 3 -or (Split-Path $grouped[0] -Leaf) -ne 'demo.zip' -or
        (Split-Path $grouped[1] -Leaf) -ne 'demo.part1.rar') {throw 'Duplicate jobs for selected volumes'}
    foreach ($bad in 'missing.002','missing.z01','missing.part2.rar') {
        [IO.File]::WriteAllText("$work/$bad",'bad')
        try {
            $null = Invoke-ArchiveMethod $inspect @("$work/$bad",$cancel)
            throw 'Missing volume accepted'
        } catch {
            if ($_.Exception.GetBaseException().Message -notmatch '缺少') { throw }
        }
    }
    $cases = @(
        @('demo.z01', $null, $false, 'demo.txt', 'hello volumes!'),
        @('demo.part2.rar', $null, $false, 'demo.txt', 'hello volumes!'),
        @('pieces.zip.001', $null, $false, 'demo.txt', 'hello volumes!'),
        @('pieces.7z.002', $null, $false, 'demo.txt', 'hello volumes!'),
        @('plain.7z', $null, $false, '包/示例 [1].txt', "7z integration fixture`n"),
        @('encrypted.7z', $password, $true, '包/示例 [1].txt', "7z integration fixture`n"),
        @('plain-rar5.rar', $null, $false, 'helloworld.txt', "hello libarchive test suite!`n"),
        @('encrypted-rar4.rar', '12345678', $false, 'foo.txt', "data of foo.txt`n"),
        @('headers-rar4.rar', '12345678', $true, 'bar.txt', "data of bar.txt`n"),
        @('headers-rar5.rar', 'Demo-Code-For-Test', $true, 'secure.txt', "RAR5 integration fixture`n")
    )
    foreach ($case in $cases) {
        $path = Join-Path $work $case[0]
        $package = Invoke-ArchiveMethod $inspect @($path, $cancel)
        $type = $package.GetType()
        if ($type.GetField('Encrypted', $fields).GetValue($package) -ne ($null -ne $case[1]) -or
            $type.GetField('HiddenDirectory', $fields).GetValue($package) -ne $case[2]) { throw "Wrong password status: $($case[0])" }
        if ($null -ne $case[1]) {
            $rejected = $false
            try {
                Invoke-ArchiveMethod $extract @($path, $work, 'different fixture password', $progress, $cancel) | Out-Null
            } catch {
                if ($_.Exception.GetBaseException().GetType().FullName -ne 'DirectUnzip.ArchivePasswordException') { throw }
                $rejected = $true
            }
            if (!$rejected) { throw "Incorrect code accepted: $($case[0])" }
        }
        $checked = Invoke-ArchiveMethod ($reader.GetMethod('VerifyAll',$methods)) @($path,$case[1],$progress,$cancel)
        if ($checked -lt 1) {throw "Native integrity test skipped: $path"}
        $nativeMember = if ($case[0] -like '*.7z') { $case[3].Replace('/','\') } else { $case[3] }
        $bytes = Invoke-ArchiveMethod ($reader.GetMethod('Preview',$methods)) @($path,$nativeMember,$case[1],$cancel)
        if ([Text.Encoding]::UTF8.GetString($bytes) -cne $case[4]) { throw "Preview changed: $($case[0])" }
        $result = Invoke-ArchiveMethod $extract @($path, $work, $case[1], $progress, $cancel)
        if ([IO.File]::ReadAllText((Join-Path $result $case[3])) -cne $case[4]) { throw "Output changed: $($case[0])" }
    }
    'Windows extracted plain and encrypted RAR and 7z and rejected incorrect codes.'

    $android = Join-Path $project 'android/src/cn/directunzip/mobile'
    & (Join-Path $JdkDir 'bin/javac.exe') -encoding UTF-8 -d $work `
        (Join-Path $android 'ArchiveEngine.java') (Join-Path $android 'NativeArchiveReader.java') (Join-Path $android 'VolumeSet.java') (Join-Path $android 'FilePreview.java') `
        (Join-Path $PSScriptRoot 'NativeArchiveSmoke.java')
    if ($LASTEXITCODE -ne 0) { throw 'Unable to compile the Android archive integration test.' }
    $password | Set-Content -LiteralPath "$work/fixture-code.txt" -Encoding utf8NoBOM
    & (Join-Path $JdkDir 'bin/java.exe') -cp $work cn.directunzip.mobile.NativeArchiveSmoke $engine $work
    if ($LASTEXITCODE -ne 0) { throw 'Android archive integration test failed.' }
} finally {
    $folder = Get-Item -LiteralPath $work -Force
    if ($folder.Parent.FullName -eq $tempRoot -and $folder.Name -match '^directunzip-archive-test-[0-9a-f]{32}$' -and
        -not ($folder.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $folder.FullName -Recurse -Force
    }
}
