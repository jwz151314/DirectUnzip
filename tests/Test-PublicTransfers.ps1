param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$JdkDir
)
$ErrorActionPreference = 'Stop'
$tempRoot = [IO.Path]::GetTempPath().TrimEnd('\')
$dir = Join-Path $tempRoot ('du-transfer-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($dir) > $null
$assembly = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
$static = [Reflection.BindingFlags]'Static,NonPublic'
$instance = [Reflection.BindingFlags]'Instance,NonPublic'
function Invoke-Transfer($Type, $Method, [object[]]$Values) {
    $argsArray = [object[]]::new($Values.Count)
    for ($i=0; $i -lt $Values.Count; $i++) { $argsArray[$i] = $Values[$i].PSObject.BaseObject }
    $assembly.GetType("DirectUnzip.$Type", $true).GetMethod($Method,$static).Invoke($null,$argsArray)
}
$parts = @()
try {
    $policy = $assembly.GetType('DirectUnzip.PublicTransfers',$true)
    $current = [Activator]::CreateInstance($policy,$true)
    $policy.GetField('Current',$static).SetValue($null,$current)
    $mode = $policy.GetField('Mode',$instance)
    if ($mode.GetValue($current) -ne 0) { throw 'Fast extraction should be the default.' }
    $mode.SetValue($current,1)
    $policy.GetField('GiB',$instance).SetValue($current,9)
    $budget = $policy.GetProperty('Budget',$instance)
    if ($budget.GetValue($current) -ne 9GB) { throw 'Custom capacity not applied' }
    $policy.GetField('Unlimited',$instance).SetValue($current,$true)
    if ($budget.GetValue($current) -ne [long]::MaxValue) { throw 'Unlimited capacity not applied' }
    try {
        Invoke-Transfer PublicTransfers CheckSpace @($dir,[long]::MaxValue)
        throw 'Disk reserve not enforced'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.InnerException.Message -notlike '*空间不足*') { throw }
    }

    $sample = Join-Path $dir 'sample.bin'
    $cover = Join-Path $dir 'cover.mp4'
    $movie = Join-Path $dir 'outer.mp4'
    $data = [byte[]]::new(9MB + 51)
    [Random]::new(77).NextBytes($data)
    [IO.File]::WriteAllBytes($sample,$data)
    [IO.File]::WriteAllBytes($cover,[Convert]::FromHexString(
        '000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000006d64617400'))
    $code = 'fixture-only'
    $progress = [Progress[int]]::new()
    $cancel = [Threading.CancellationToken]::None
    $packArgs = @($sample,$cover,$movie,$code,$progress,$cancel)
    $part = Invoke-Transfer ResumeFile Location @("pack`n$movie`n$cover`n$sample")
    $parts += $part
    Invoke-Transfer EncryptedVideoWriter Create $packArgs
    $original = (Get-FileHash $movie).Hash
    if ((Invoke-Transfer ArchiveReader VerifyAll @($movie,$code,$progress,$cancel)) -lt 1) {throw 'MP4 verification failed'}
    try {
        Invoke-Transfer ArchiveReader VerifyAll @($movie,'fixture-mismatch',$progress,$cancel)
        throw 'Verification accepted an incorrect code'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.GetBaseException().GetType().Name -ne 'ArchivePasswordException') { throw }
    }

    # Simulate an interrupted write in the middle of an AES block, then retry.
    $resumeEnabled=$assembly.GetType('DirectUnzip.ResumeFile').GetMethod('Enabled',$static)
    $resumeFlag=$policy.GetField('Resume',$instance)
    $identity="pack`n$movie`n$cover`n$sample"
    if ($resumeFlag.GetValue($current) -or $resumeEnabled.Invoke($null,@([long]9MB,$identity))) {
        throw 'New video jobs must write directly by default'
    }
    $resumeFlag.SetValue($current,$true)
    if (!$resumeEnabled.Invoke($null,@([long]9MB,$identity)) -or $resumeEnabled.Invoke($null,@([long]7MB,$identity))) {
        throw 'Explicit packaging resume threshold changed'
    }
    $resumeFlag.SetValue($current,$false)
    $movieBytes = [IO.File]::ReadAllBytes($movie)
    $stream = Invoke-Transfer ResumeFile Open @("pack`n$movie`n$cover`n$sample",[long]$movieBytes.Length,$progress)
    try { $stream.Write($movieBytes,0,3MB+7) } finally { $stream.Dispose() }
    if (!$resumeEnabled.Invoke($null,@([long]9MB,$identity))) { throw 'Existing video checkpoint missed after upgrade' }
    $configured=$policy.GetField('ResumeConfigured',$instance)
    $configured.SetValue($current,$true)
    if ($resumeEnabled.Invoke($null,@([long]9MB,$identity))) { throw 'Explicit direct choice ignored' }
    $configured.SetValue($current,$false)
    [IO.File]::Delete($movie)
    Invoke-Transfer EncryptedVideoWriter Create $packArgs
    if ((Test-Path $part) -or (Get-FileHash $movie).Hash -cne $original) { throw 'Packaging did not reuse the encrypted prefix.' }

    $length = (Get-Item $movie).Length
    $part = Invoke-Transfer ResumeFile Location @("extract`n$movie`n$length`n$dir`nsample.bin")
    $parts += $part
    $extractArgs = @($movie,$dir,$code,$progress,$cancel)
    $id = "extract`n$movie`n$length`n$dir`nsample.bin"
    $stream = Invoke-Transfer ResumeFile Open @($id,[long]$data.Length,$progress)
    try { $stream.Write($data,0,2MB+13) } finally { $stream.Dispose() }
    $use = $policy.GetMethod('UseCheckpoint',$instance)
    $values = @($id,$dir.PSObject.BaseObject,[long]$data.Length,[long]$data.Length)
    $mode.SetValue($current,0)
    if ($use.Invoke($current,$values)) { throw 'Fast mode used a checkpoint' }
    $mode.SetValue($current,2)
    if (!$use.Invoke($current,$values)) { throw 'Smart mode missed an existing checkpoint' }
    $values[0] = $id + '.new'
    if ($use.Invoke($current,$values)) { throw 'Smart mode created a small checkpoint' }
    $mode.SetValue($current,1)
    $good = [IO.File]::ReadAllBytes($part)
    if ([Convert]::ToHexString($good,0,64) -eq [Convert]::ToHexString($data,0,64)) { throw 'Unprotected checkpoint.' }
    $bad = $good.Clone()
    $bad[123] = $bad[123] -bxor 1
    [IO.File]::WriteAllBytes($part,$bad)
    try {
        Invoke-Transfer ArchiveReader Extract $extractArgs
        throw 'Corrupt checkpoint accepted'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.InnerException.Message -notlike '*断点校验失败*') { throw }
    }
    [IO.File]::WriteAllBytes($part,$good)
    $output = Invoke-Transfer ArchiveReader Extract $extractArgs
    if ((Test-Path $part) -or (Get-FileHash (Join-Path $output 'sample.bin')).Hash -cne (Get-FileHash $sample).Hash) {
        throw 'Resumed extraction byte mismatch'
    }
    $inner = Join-Path $dir 'small.zip'
    $zip = [IO.Compression.ZipFile]::Open($inner,'Create')
    try {
        $stream = $zip.CreateEntry('one.txt').Open()
        try { $stream.WriteByte(7) } finally { $stream.Dispose() }
    } finally { $zip.Dispose() }
    foreach ($level in 1..2) {
        $outer = Join-Path $dir "level$level.zip"
        $zip = [IO.Compression.ZipFile]::Open($outer,'Create')
        try { $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$inner,(Split-Path $inner -Leaf)) }
        finally { $zip.Dispose() }
        $inner = $outer
    }
    $optionsType = $assembly.GetType('DirectUnzip.ExtractionOptions',$true)
    foreach ($test in @(@(1, [long]::MaxValue, 1), @(2, [long]0, 0), @(2, [long]::MaxValue, 2))) {
        $opt = [Activator]::CreateInstance($optionsType,$true)
        $optionsType.GetField('ExpandNested',$instance).SetValue($opt,$true)
        $optionsType.GetField('Depth',$instance).SetValue($opt,$test[0])
        $optionsType.GetField('RemainingBytes',$instance).SetValue($opt,$test[1])
        $folder = Invoke-Transfer ArchiveReader ExtractWithOptions @($outer,$dir,'',$progress,$cancel,$false,$opt)
        if ($optionsType.GetField('Expanded',$instance).GetValue($opt) -ne $test[2] -or
            (Test-Path (Join-Path $folder 'level1/small/one.txt')) -ne ($test[2] -eq 2)) {
            throw 'Recursive extraction ignored the configured depth or byte limit.'
        }
    }
    if (!(Invoke-Transfer ArchiveReader HighExpansion @([long]1GB,[long]1MB)) -or
        (Invoke-Transfer ArchiveReader HighExpansion @([long]1GB,[long]10MB)) -or
        !(Invoke-Transfer ExtractionOptions Runnable @('setup.APK')) -or
        (Invoke-Transfer ExtractionOptions Runnable @('setup.apk.txt'))) { throw 'Risk detection failed.' }
    foreach ($malicious in @('../escape.txt','C:/escape.txt','shortcut')) {
        $testZip = Join-Path $dir ([Guid]::NewGuid().ToString('N') + '.zip')
        $zip = [IO.Compression.ZipFile]::Open($testZip,'Create')
        try {
            $entry = $zip.CreateEntry($malicious)
            if ($malicious -eq 'shortcut') { $entry.ExternalAttributes = [int]0xa1ff0000 }
        } finally { $zip.Dispose() }
        try {
            Invoke-Transfer ArchiveReader Extract @($testZip,$dir,'',$progress,$cancel)
            throw "Unsafe member accepted: $malicious"
        } catch [System.Management.Automation.MethodInvocationException] {
            if ($_.Exception.GetBaseException() -isnot [IO.InvalidDataException]) { throw }
        }
    }
    'Windows verified resumed video output and extraction, checkpoint rejection, disk, depth and capacity limits.'

    $android = Join-Path (Split-Path $PSScriptRoot -Parent) 'android/src/cn/directunzip/mobile'
    $sources = @('ArchiveEngine.java','VideoEngine.java','ResumeOutput.java','ProtectedParts.java','TransferMeter.java','VideoSpace.java') | ForEach-Object { Join-Path $android $_ }
    & (Join-Path $JdkDir 'bin/javac.exe') -encoding UTF-8 -d $dir @sources (Join-Path $PSScriptRoot 'ResumeSmoke.java') (Join-Path $PSScriptRoot 'PartKey.java')
    if ($LASTEXITCODE) { throw 'Failed to compile resume tests.' }
    & (Join-Path $JdkDir 'bin/java.exe') -cp $dir cn.directunzip.mobile.ResumeSmoke $dir
    if ($LASTEXITCODE) { throw 'Android resume tests failed.' }
} finally {
    foreach ($path in $parts) {
        if ((Test-Path -LiteralPath $path) -and (Split-Path $path -Leaf) -match '^[0-9a-f]{64}\.du2$') {
            Remove-Item -LiteralPath $path
        }
    }
    $item = Get-Item -LiteralPath $dir
    if ($item.Parent.FullName -eq $tempRoot -and $item.Name -match '^du-transfer-[0-9a-f]{32}$' -and
        !($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $item.FullName -Recurse -Force
    }
}
