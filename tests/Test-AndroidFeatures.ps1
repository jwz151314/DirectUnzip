#requires -Version 7.2
param(
    [Parameter(Mandatory)][string]$JdkDir,
    [Parameter(Mandatory)][string]$PlatformJar,
    [switch]$Offline
)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$cache=(New-Item -ItemType Directory -Force -Path "$root/.cache/robo119").FullName
$jdk=(Resolve-Path $JdkDir).Path
$sdk=(Resolve-Path $PlatformJar).Path
$run=[IO.Directory]::CreateDirectory((Join-Path $cache ('run-'+[Guid]::NewGuid().ToString('N')))).FullName
try {
    $deps=foreach ($line in Get-Content -LiteralPath "$PSScriptRoot/robolectric.lock") {
        $hash,$key=$line.Split(' ')
        $path=Join-Path $cache ([IO.Path]::GetFileName($key))
        if (!(Test-Path -LiteralPath $path)) {
            if ($Offline) {throw "Missing cached dependency $key"}
            $repo=if ($key.StartsWith('androidx/')) {'https://dl.google.com/dl/android/maven2'} else {'https://repo.maven.apache.org/maven2'}
            Invoke-WebRequest -Uri "$repo/$key" -OutFile "$run/download" -TimeoutSec 600
            if ((Get-FileHash "$run/download").Hash -ne $hash){throw "Checksum mismatch: $key"}
            Move-Item -LiteralPath "$run/download" -Destination $path
        }
        if ((Get-FileHash -LiteralPath $path).Hash -ne $hash){throw "Checksum mismatch: $key"}
        if ($key.EndsWith('.aar')) {
            $lib=Join-Path $run ([IO.Path]::ChangeExtension([IO.Path]::GetFileName($path),'jar'))
            $aar=[IO.Compression.ZipFile]::OpenRead($path)
            try { [IO.Compression.ZipFileExtensions]::ExtractToFile($aar.GetEntry('classes.jar'),$lib) }
            finally { $aar.Dispose() }
            $lib
        } elseif (!$key.Contains('android-all-instrumented')) { $path }
    }

    $app=[Reflection.Assembly]::LoadFrom("$root/dist/公用版/解读.exe")
    $flags=[Reflection.BindingFlags]'Static,NonPublic'
    $writer=$app.GetType('DirectUnzip.EncryptedVideoWriter',$true)
    $parts=$app.GetType('DirectUnzip.VideoParts',$true)
    $token=[Threading.CancellationToken]::None
    $source="$run/data.bin"
    $cover="$run/cover.mp4"
    $video="$run/test.mp4"
    $hex='000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400'
    [IO.File]::WriteAllBytes($cover,[Convert]::FromHexString($hex))
    $data=[IO.File]::Create($source)
    try {$data.SetLength(101MB)}finally{$data.Dispose()}
    $size=$writer.GetMethod('Estimate',$flags).Invoke($null,@([string[]]@($source),$cover,$false,$token))
    $writer.GetMethod('Create',$flags).Invoke($null,@($source,$cover,$video,'fixture',[System.Progress[int]]::new(),$token))
    if ([math]::Abs($size-(Get-Item $video).Length) -gt 8){throw 'Incorrect size estimate'}
    $count=$parts.GetMethod('Split',$flags).Invoke($null,@($video,[long]100MB,$token))
    if ($count -ne 2){throw 'Expected two volumes'}
    $first=(Get-ChildItem -LiteralPath $run -Filter '*.mp4.001')[0]
    if ($first.Length -ne 100MB){throw 'Wrong volume size'}
    $joined=$parts.GetMethod('Join',$flags).Invoke($null,@($first.FullName,"$run/joined.mp4",$token))
    if ((Get-FileHash $video).Hash -ne (Get-FileHash $joined).Hash){throw 'Reassembly mismatch'}

    $src=(Get-ChildItem "$root/android/src" -Recurse -Filter *.java).FullName
    Copy-Item -LiteralPath "$root/dist/公用版/解读.apk" -Destination "$run/app.apk"
    Copy-Item -LiteralPath "$root/android/AndroidManifest.xml" -Destination $run
    Copy-Item -LiteralPath "$PSScriptRoot/save-cases.txt" -Destination $run
    $null=New-Item -ItemType Directory -Force "$run/out/com/android/tools"
    @('android_resource_apk=app.apk','android_merged_manifest=AndroidManifest.xml','android_custom_package=cn.directunzip.publicapp') |
        Set-Content "$run/out/com/android/tools/test_config.properties" -Encoding ascii
    $classpath=$deps -join ';'
    Push-Location $run
    try {
        & "$jdk/bin/javac.exe" -encoding UTF-8 --release 8 -cp "$classpath;$sdk" -d out @src "$PSScriptRoot/PublicUiTest.java"
        if ($LASTEXITCODE){throw 'Android feature tests did not compile'}
        & "$jdk/bin/java.exe" --add-opens java.base/java.io=ALL-UNNAMED "-Djava.io.tmpdir=$run" "-Dvideo.case=$run" '-Drobolectric.offline=true' "-Drobolectric.dependency.dir=$cache" '-Dfile.encoding=UTF-8' -cp "out;$classpath;$sdk" org.junit.runner.JUnitCore cn.directunzip.mobile.PublicUiTest
        if ($LASTEXITCODE){throw 'Android simulated feature checks failed'}
    } finally {Pop-Location}
} finally {
    $dir=Get-Item -LiteralPath $run
    if ($dir.Parent.FullName -eq $cache -and $dir.Name -match '^run-[0-9a-f]{32}$' -and
            !($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $dir.FullName -Recurse -Force
    }
}
