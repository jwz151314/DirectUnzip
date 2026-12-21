param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$JdkDir,
    [switch]$Benchmark
)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetTempPath().TrimEnd('\')
$dir = Join-Path $root ('du-speed-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($dir) > $null
$app = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
$policy = $app.GetType('DirectUnzip.PublicTransfers',$true)
$settings = $policy.GetField('Current','Static,NonPublic')
$saved = $settings.GetValue($null)
$current = [Activator]::CreateInstance($policy,$true)
$mode = $policy.GetField('Mode','Instance,NonPublic')
$extract = $app.GetType('DirectUnzip.ArchiveReader').GetMethod('Extract',[Reflection.BindingFlags]'Static,NonPublic')
function Assert-Files([string]$output) {
    foreach ($path in $expected.Keys) {
        if ((Get-FileHash -LiteralPath (Join-Path $output $path)).Hash -ne $expected[$path]) {
            throw "Wrong bytes for $output/$path"
        }
    }
}
try {
    $settings.SetValue($null,$current)
    $engineSource = Join-Path (Split-Path $PSScriptRoot -Parent) 'android/src/cn/directunzip/mobile/ArchiveEngine.java'
    & "$JdkDir/bin/javac.exe" -encoding UTF-8 -d $dir $engineSource "$PSScriptRoot/FastExtractionSmoke.java"
    if ($LASTEXITCODE) { throw 'Failed to compile extraction tests' }
    $random = [Random]::new(17)
    foreach ($count in 1,4,19) {
        $size = if ($count -eq 19) { 8197 } elseif ($Benchmark) { 64MB / $count } else { 12MB / $count }
        $archive = Join-Path $dir "$count.zip"
        $expected = @{}
        $zip = [IO.Compression.ZipFile]::Open($archive,'Create')
        try {
            for ($k=0; $k -lt $count; $k++) {
                $path = "data/$k.bin"
                $data = [byte[]]::new($size)
                $random.NextBytes($data)
                $expected[$path] = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($data))
                $entry = $zip.CreateEntry($path,'Fastest')
                # Put the second header across the 64 KiB central directory read boundary.
                if ($count -eq 19 -and !$k) { $entry.Comment = 'x' * 65463 }
                $stream = $entry.Open()
                try { $stream.Write($data,0,$data.Length) } finally { $stream.Dispose() }
            }
        } finally { $zip.Dispose() }

        foreach ($index in 0,1,2) {
            $mode.SetValue($current,$index)
            $dest = [IO.Directory]::CreateDirectory("$dir/win-$count-$index").FullName
            $values = @($archive.PSObject.BaseObject,$dest.PSObject.BaseObject,'',[Progress[int]]::new(),[Threading.CancellationToken]::None)
            $watch = [Diagnostics.Stopwatch]::StartNew()
            $output = $extract.Invoke($null,$values)
            $watch.Stop()
            'Windows {0} files {1}: {2:F1} MiB/s' -f $count,@('fast','stable','smart')[$index],($size*$count/1MB/$watch.Elapsed.TotalSeconds)
            Assert-Files $output
        }
        $dest = "$dir/android-$count"
        & "$JdkDir/bin/java.exe" -XX:ActiveProcessorCount=4 -cp $dir cn.directunzip.mobile.FastExtractionSmoke $archive $dest
        if ($LASTEXITCODE) { throw 'Android direct extraction test failed' }
        Assert-Files $dest

        # Damage the first compressed member. No partial tree may escape staging.
        $stream = [IO.File]::Open($archive,'Open','ReadWrite')
        try {
            $stream.Position = 4096
            $value = $stream.ReadByte()
            $stream.Position = 4096
            $stream.WriteByte($value -bxor 1)
        } finally { $stream.Dispose() }
        $mode.SetValue($current,0)
        $dest = [IO.Directory]::CreateDirectory("$dir/bad-$count").FullName
        $values[1] = $dest.PSObject.BaseObject
        try {
            $null = $extract.Invoke($null,$values)
            throw 'Damaged archive accepted'
        } catch [System.Management.Automation.MethodInvocationException] {
            if ($_.Exception.GetBaseException() -isnot [IO.InvalidDataException]) { throw }
        }
        if (Get-ChildItem -LiteralPath $dest -Force) { throw 'Incomplete files after failure' }
    }
    'Verified pipelined and parallel output, progress, cancellation and write failures.'
} finally {
    $settings.SetValue($null,$saved)
    $item = Get-Item -LiteralPath $dir
    if ($item.Parent.FullName -eq $root -and $item.Name -match '^du-speed-[0-9a-f]{32}$' -and
        !($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $item.FullName -Recurse -Force
    }
}
