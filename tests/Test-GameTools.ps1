param(
    [Parameter(Mandatory)][string]$WindowsExe,
    [Parameter(Mandatory)][string]$JdkDir
)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetTempPath().TrimEnd('\')
$work = [IO.Directory]::CreateDirectory((Join-Path $root ('du-game-' + [guid]::NewGuid().ToString('N')))).FullName
$app = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
$static = [Reflection.BindingFlags]'Static,NonPublic'
$fields = [Reflection.BindingFlags]'Instance,NonPublic'
$reader = $app.GetType('DirectUnzip.ArchiveReader',$true)
$ct = [Threading.CancellationToken]::None
$extract = $reader.GetMethod('ExtractWithOptions',$static)
$preview = $reader.GetMethod('Preview',$static)
function New-Sample([string]$name,[string[]]$entries) {
    $zip = [IO.Compression.ZipFile]::Open("$work/$name",'Create')
    try {
        foreach ($entry in $entries) {
            $stream = $zip.CreateEntry($entry).Open()
            try {
                if ($entry.EndsWith('/')) { continue }
                if ($entry.EndsWith('large.txt')) { $stream.Write([byte[]]::new(1MB+1)) }
                elseif ($entry.EndsWith('.png')) {
                    $stream.Write([IO.File]::ReadAllBytes("$PSScriptRoot/../android/res/drawable-nodpi/jiedu.png"))
                } else { $stream.Write([Text.Encoding]::Unicode.GetPreamble()); $stream.Write([Text.Encoding]::Unicode.GetBytes('使用说明')) }
            } finally { $stream.Dispose() }
        }
    } finally { $zip.Dispose() }
}
function Assert-Rejected([scriptblock]$run) {
    try {
        & $run | Out-Null
        throw 'Unsafe request was accepted'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.GetBaseException() -isnot [IO.InvalidDataException]) { throw }
    }
}
try {
    $path = "$work/游戏.zip"
    $prefix = '外层/作品/'
    New-Sample '游戏.zip' @('外层/','外层/作品/','外层/作品/空目录/','外层/作品/unins000.exe','外层/作品/start.exe',
        '外层/作品/play_cn.exe','外层/作品/说明.txt','外层/作品/image.png','外层/作品/large.txt','外层/作品/data/1.bin')
    $text = $preview.Invoke($null,@($path,"$($prefix)说明.txt",'',$ct))
    $viewer = $app.GetType('DirectUnzip.FilePreview',$true)
    if ($viewer.GetMethod('Decode',$static).Invoke($null,(,$text)) -cne '使用说明') { throw 'UTF-16 preview failed' }
    $picture = $preview.Invoke($null,@($path,"$($prefix)image.png",'',$ct))
    $check = $viewer.GetMethod('CheckPicture',$static)
    $check.Invoke($null,(,$picture))
    $picture[16] = 1
    Assert-Rejected { $check.Invoke($null,(,$picture)) }
    Assert-Rejected { $preview.Invoke($null,@($path,"$($prefix)large.txt",'',$ct)) }
    Assert-Rejected { $preview.Invoke($null,@($path,"$($prefix)play_cn.exe",'',$ct)) }
    $type = $app.GetType('DirectUnzip.ExtractionOptions',$true)
    $options = [Activator]::CreateInstance($type,$true)
    $type.GetField('English',$fields).SetValue($options,$true)
    $type.GetField('Compact',$fields).SetValue($options,$true)
    $arguments = @($path,$work.PSObject.BaseObject,'',[Progress[int]]::new(),$ct,$false,$options)
    $result = $extract.Invoke($null,$arguments)
    if ((Split-Path $result -Leaf) -cne 'Game_play_cn' -or $type.GetField('Launcher',$fields).GetValue($options) -cne 'play_cn.exe' -or
        !(Test-Path -LiteralPath "$result/空目录" -PathType Container) -or !(Test-Path -LiteralPath "$result/data/1.bin")) {
        throw 'English folder, common roots, launcher ranking or empty directory changed'
    }
    if ($result -eq $extract.Invoke($null,$arguments)) {throw 'Existing result was overwritten'}
    New-Sample 'unsafe.zip' @('../bad/file.txt')
    $arguments[0] = "$work/unsafe.zip"
    Assert-Rejected { $extract.Invoke($null,$arguments) }
    $prepend = $app.GetType('DirectUnzip.GameSettings',$true).GetMethod('Prepend',$static)
    $history = $prepend.Invoke($null,@(("new"+[char]10+"entry"),([string[]](1..31))))
    if ($history.Count -ne 30 -or $history[0] -ne 'new entry' -or $history[-1] -ne '29') {throw 'History limit'}
    $java = "$PSScriptRoot/../android/src/cn/directunzip/mobile"
    & "$JdkDir/bin/javac.exe" -encoding UTF-8 -d $work "$java/ArchiveEngine.java" "$java/GamePlan.java" "$java/FilePreview.java" "$PSScriptRoot/GameSmoke.java"
    if ($LASTEXITCODE) { throw 'Game tests did not compile' }
    & "$JdkDir/bin/java.exe" -cp $work cn.directunzip.mobile.GameSmoke $work
    if ($LASTEXITCODE) { throw 'Android organizer tests failed' }
    'Both clients verified launch suggestions, safe output names, compact paths, preview and history.'
} finally {
    $folder = Get-Item -LiteralPath $work
    if ($folder.Parent.FullName -eq $root -and $folder.Name -match '^du-game-[0-9a-f]{32}$' -and
        !($folder.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $folder.FullName -Recurse -Force
    }
}
