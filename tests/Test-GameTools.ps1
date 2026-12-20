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
    $game=$app.GetType('DirectUnzip.GameTools',$true)
    $save=New-Item -ItemType Directory -Path "$work/save"
    [IO.File]::WriteAllText("$save/slot.dat","slot A")
    $index="$work/saves.txt"
    $integrity=$game.GetMethod('Integrity',$static)
    [IO.File]::WriteAllText("$save/missing.dat","data")
    $null=$integrity.Invoke($null,@($save.FullName,$index,$true))
    [IO.File]::Move("$save/missing.dat","$save/new.dat")
    [IO.File]::WriteAllText("$save/slot.dat","slot B")
    if ($integrity.Invoke($null,@($save.FullName,$index,$false)) -notmatch '缺失 1 · 变化 1 · 新增 1'){throw 'Manifest mismatch'}
    [IO.File]::WriteAllText("$save/slot.dat","slot A")
    $lines=[IO.File]::ReadAllLines($index)
    foreach($invalid in '',($lines[0] + "`n" + $lines[1]),'abc|unknown.txt') {
        [IO.File]::WriteAllText($index,$invalid)
        Assert-Rejected {$integrity.Invoke($null,@($save.FullName,$index,$false))}
    }
    [IO.File]::WriteAllLines($index,[string[]]$lines[1..2])
    if ($integrity.Invoke($null,@($save.FullName,$index,$false)) -notmatch '缺失 1 · 变化 0 · 新增 1'){throw 'Legacy index'}
    $null=New-Item -ItemType Directory -Path "$save/config/empty"
    $snapshot=$game.GetMethod('Snapshot',$static)
    try {
        $snapshot.Invoke($null,@($save.FullName,"$save/config",$false))
        throw 'Backup allowed inside source'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.GetBaseException().Message -notmatch '来源文件夹之外') {throw}
    }
    $backup=$snapshot.Invoke($null,@($save.FullName,$work,$false))
    [IO.File]::WriteAllText("$save/slot.dat","slot B")
    $restored=$snapshot.Invoke($null,@($backup,$work,$true))
    if ([IO.File]::ReadAllText("$restored/slot.dat") -ne 'slot A' -or [IO.File]::ReadAllText("$save/slot.dat") -ne 'slot B') {throw 'Snapshot overwrote live data'}
    if (![IO.Directory]::Exists("$restored/config/empty")) {throw 'Empty directory lost during save backup'}
    if ($game.GetMethod('Diagnosis',$static).Invoke($null,@("fault in dxgi.dll")) -notmatch 'DirectX') {throw 'Diagnostic'}
    # The same title in another user-data location must be considered, unrelated titles ignored.
    $scan=$app.GetType('DirectUnzip.SaveSearch',$true).GetMethod('Scan',$static)
    $sample="$work/花月"
    $locations=[string[]]@("$work/My Games","$work/RenPy")
    foreach($name in '花月/www/save/file1.rpgsave','花月/www/save/global.json','花月/Save01.rvdata2',
            '花月/Game.exe','花月/Novel.exe','花月/Backup-old/slot.sav','花月/assets/img.png',
            '花月/存档/profile.bin','花月/Restored-123/slot.sav','花月/data/Actors.rvdata2',
            'My Games/花月/Saved/SaveGames/Profile.SAV','My Games/Game/slot.sav',
            'My Games/花月2/save/data.sav','RenPy/Novel-12345678/auto-1-LT1.save') {
        $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$work/$name"))
        [IO.File]::WriteAllText("$work/$name",'test')
    }
    $null=[IO.Directory]::CreateDirectory("$sample/savedata")
    $manual=$game.GetMethod('Saves',$static).Invoke($null,@($sample))
    if ([IO.Path]::GetFullPath($manual) -ne [IO.Path]::GetFullPath("$sample/savedata")) {throw 'Manual backup suggestion changed'}
    $found=$scan.Invoke($null,@($sample,$locations))
    $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
    $folders=@($hits | ForEach-Object { $_.GetType().GetField('Folder',$fields).GetValue($_).Replace('\','/') })
    if ($folders.Count -ne 5 -or $folders[0] -notlike '*/Save*' -or $folders[-1] -notlike '*/存档') {throw "Detection or priority: $folders"}
    foreach ($path in '花月/www/save','花月','花月/存档','My Games/花月/Saved/SaveGames','RenPy/Novel-12345678') {
        if ($folders -notcontains ("$work/$path".Replace('\','/'))) {throw "Missing save $path in $folders"}
    }
    $copySave=$game.GetMethod('CopyDetected',$static)
    foreach ($hit in $hits) {
        $folder=$hit.GetType().GetField('Folder',$fields).GetValue($hit)
        $only=$hit.GetType().GetField('FilesOnly',$fields).GetValue($hit)
        if ($folder -eq [IO.Path]::GetFullPath($sample)) {
            if (!$only) {throw 'Selected whole game'}
            $slots=$copySave.Invoke($null,@($hit,$work))
            if ((Get-ChildItem -LiteralPath $slots).Count -ne 1 -or !(Test-Path "$slots/Save01.rvdata2")) {throw 'Mixed folder copied game files'}
            try {
                $copySave.Invoke($null,@($hit,"$sample/assets"))
                throw 'Nested destination allowed in mixed directory'
            } catch [System.Management.Automation.MethodInvocationException] {
                if ($_.Exception.GetBaseException().Message -notmatch '来源文件夹之外') {throw}
            }
        } elseif ($folder -like '*\www\save') {
            if ($only) {throw 'RPG save directory lost companion files'}
            $slots=$copySave.Invoke($null,@($hit,$work))
            if (!(Test-Path "$slots/global.json") -or !(Test-Path "$slots/file1.rpgsave")) {throw 'Missing save metadata'}
        }
    }
    $none=$scan.Invoke($null,@("$sample/assets",[string[]]@()))
    if ($none.GetType().GetField('Results',$fields).GetValue($none).Count) {throw 'False positive for pictures'}
    # BGI keeps global state outside UserData. Never mix in bundled full-CG copies.
    $bgi="$work/bgi/さくらの雲＊スカアレットの恋"
    $expected=@('BGI.gdb','UserData/Sakura000.sud','UserData/Sakura089.SUD')
    foreach($name in ($expected+@('全CG存档/BGI.gdb','system.arc','Game.exe','UserData/说明.txt',
            'UserData/cache.bin','UserData/old/other.sud','other/test.sud','data.gdb'))) {
        $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$bgi/$name"))
        [IO.File]::WriteAllText("$bgi/$name",$name)
    }
    $found=$scan.Invoke($null,@("$bgi/",[string[]]@()))
    $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
    if ($hits.Count -ne 1 -or $hits[0].ToString() -notmatch 'BGI.gdb.*UserData.*2 个') {throw "BGI detection: $hits"}
    $detected=$game.GetMethod('CopyDetected',$static)
    $copy=$detected.Invoke($null,@($hits[0],$work))
    $restored=$snapshot.Invoke($null,@($copy,$work,$true))
    foreach($outDir in $copy,$restored) {
        if ((Get-ChildItem -LiteralPath $outDir -Recurse -File).Count -ne 3) {throw "Wrong BGI scope: $outDir"}
        foreach($name in $expected) {
            if ([IO.File]::ReadAllText("$outDir/$name") -cne $name) {throw "Wrong BGI file: $name"}
        }
    }
    $single=$scan.Invoke($null,@("$bgi/UserData",[string[]]@()))
    $singleHits=$single.GetType().GetField('Results',$fields).GetValue($single)
    if ($singleHits.Count -ne 1) {throw 'UserData-only selection was not recognized'}
    $slots=$detected.Invoke($null,@($singleHits[0],$work))
    if ((Get-ChildItem -LiteralPath $slots -Recurse -File).Count -ne 2 -or !(Test-Path "$slots/Sakura000.sud")) {
        throw 'UserData-only backup included files outside selection'
    }
    [IO.File]::Move("$bgi/BGI.gdb","$bgi/old.gdb")
    try {
        $detected.Invoke($null,@($hits[0],$work))
        throw 'Incomplete BGI group accepted'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.GetBaseException().Message -notmatch '重新识别') {throw}
    }
    Write-Host 'Windows BGI grouped backup, restore, restricted selection and missing-file handling passed.'
    # Exercise the same fixture list as Android. Compare actual copied contents, not just hints.
    $tested=0
    foreach ($row in Get-Content -LiteralPath "$PSScriptRoot/save-cases.txt" -Encoding UTF8) {
        if (!$row -or $row.StartsWith('#')) {continue}
        $rel,$label,$include,$exclude=$row.Split(';')
        $fixture="$work/cases/$rel"
        $expected=@($include.Split(',') | Where-Object {$_})
        foreach ($name in ($expected+$exclude.Split(','))) {
            if (!$name) {continue}
            $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$fixture/$name"))
            [IO.File]::WriteAllText("$fixture/$name",$name)
        }
        $rootDir="$work/cases/"+$rel.Split('/')[0]
        $found=$scan.Invoke($null,@($rootDir,[string[]]@()))
        $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
        $tested++
        if ($label -eq '-') {
            if ($hits.Count) {throw "False positive in $rel : $hits"}
            continue
        }
        if ($hits.Count -ne 1 -or !$hits[0].ToString().Contains($label)) {throw "Wrong match in $rel : $hits"}
        $copy=$detected.Invoke($null,@($hits[0],$work))
        if (@(Get-ChildItem -LiteralPath $copy -Recurse -File).Count -ne $expected.Count) {throw "Wrong file count in $rel"}
        foreach ($name in $expected) {
            if ([IO.File]::ReadAllText("$copy/$name") -cne $name) {throw "Wrong file copied in $rel : $name"}
        }
    }
    if ($tested -lt 50) {throw 'Incomplete save cases'}
    foreach ($rel in 'old/SaveData/a.sud','old/game/SaveData/b.sud','old/game/BGI.kdb','old/game/BGI.hvl',
            'old/全CG存档/BGI.sdb','local/savedata/datasu.ksd','local/savedata_zh/datasu.ksd',
            'local/savedata_zh/data_0001_01.jpg','local/全CG存档/datasu.ksd') {
        $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$work/$rel"))
        [IO.File]::WriteAllText("$work/$rel",'fixture')
    }
    $found=$scan.Invoke($null,@("$work/old",[string[]]@()))
    $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
    if ($hits.Count -ne 2 -or !$hits[0].GetType().GetField('SelectedFiles',$fields).GetValue($hits[0]).SetEquals(
            [string[]]@('BGI.kdb','SaveData\b.sud')) -or
            !$hits[1].GetType().GetField('SelectedFiles',$fields).GetValue($hits[1]).SetEquals([string[]]@('a.sud'))) {
        throw 'Confused outer saves with installation or CG files'
    }
    $found=$scan.Invoke($null,@("$work/local",[string[]]@()))
    $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
    if ($hits.Count -ne 2 -or !$hits[0].ToString().EndsWith('savedata_zh')) {throw 'KAG priority or CG exclusion'}
    $gameRoot="$work/install/本地化版"
    $null=[IO.Directory]::CreateDirectory("$gameRoot/Summer_Data")
    [IO.File]::WriteAllText("$gameRoot/UnityPlayer.dll",'fixture')
    foreach($file in 'LocalLow/Studio/Summer/slot1.es3','LocalLow/Studio/Summer2/slot1.es3',
            'LocalLow/Other/Different/slot1.es3','app_userdata/本地化版/savegame.tres','app_userdata/本地化版2/savegame.tres') {
        $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$work/$file"))
        [IO.File]::WriteAllText("$work/$file",'fixture')
    }
    $found=$scan.Invoke($null,@($gameRoot,[string[]]@("$work/LocalLow","$work/app_userdata")))
    $hits=$found.GetType().GetField('Results',$fields).GetValue($found)
    $paths=@($hits | ForEach-Object {$_.GetType().GetField('Folder',$fields).GetValue($_).Replace('\','/')})
    if ($paths.Count -ne 2 -or !($paths -match '/Studio/Summer$') -or !($paths -match '/app_userdata/本地化版$')) {
        throw "External product matching failed: $paths"
    }
    Write-Host "Windows verified $tested shared save cases and restricted external product matching."
    $smart="$work/novel"
    foreach($name in 'UnityPlayer.dll','player/slot01.amber','player/slot02.amber','state/data001.blue',
            'music/BGM001.nwa','music/BGM002.nwa','assets/slot01.amber','state/debug.log','state/readme.txt') {
        $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$smart/$name"))
        [IO.File]::WriteAllText("$smart/$name",'old')
    }
    [IO.File]::SetLastWriteTimeUtc("$smart/state/data001.blue",[DateTime]::UtcNow.AddDays(-2))
    $type=$app.GetType('DirectUnzip.SaveSearch',$true)
    $smartScan=$type.GetMethod('ScanWithHints',$static)
    $results=$type.GetField('Results',$fields)
    $hints=$app.GetType('DirectUnzip.SaveHints',$true)
    $before=$smartScan.Invoke($null,@($smart,[string[]]@(),$null,''))
    $hits=$results.GetValue($before)
    if ($hits.Count -ne 1 -or $hits[0].ToString() -notmatch '疑似存档 2 个') {throw "Unexpected suggestions: $hits"}
    $unchanged=$smartScan.Invoke($null,@($smart,[string[]]@(),$before,''))
    if ($results.GetValue($unchanged).Count) {throw 'Unchanged files reported'}
    foreach($name in 'state/data001.blue','state/debug.log','assets/slot02.amber','state/readme.txt') {
        [IO.File]::WriteAllText("$smart/$name",'new')
    }
    $after=$smartScan.Invoke($null,@($smart,[string[]]@(),$before,''))
    $hits=$results.GetValue($after)
    if ($hits.Count -ne 1 -or $hits[0].ToString() -notmatch '新增或修改 1 个') {throw "Same-size edit: $hits"}
    $copy=$detected.Invoke($null,@($hits[0],$work))
    if ((Get-ChildItem -LiteralPath $copy -File).Name -join ',' -ne 'data001.blue') {throw 'Backup scope expanded'}
    $memory=$hints.GetMethod('Remember',$static).Invoke($null,@($hits[0]))
    if ($memory -match 'data001|blue|novel') { throw 'Raw path in preference' }
    [IO.File]::WriteAllText("$smart/state/data002.blue",'new')
    [IO.File]::WriteAllText("$smart/state/slot1.other",'new')
    $learned=$smartScan.Invoke($null,@($smart,[string[]]@(),$null,$memory))
    $hits=$results.GetValue($learned)
    if ($hits.Count -ne 2 -or $hits[0].ToString() -notmatch '已记住') {throw "Preference order: $hits"}
    $copy=$detected.Invoke($null,@($hits[0],$work))
    if (((Get-ChildItem -LiteralPath $copy -File).Name | Sort-Object) -join ',' -ne 'data001.blue,data002.blue') {
        throw 'Remembered patterns must include new slots only'
    }
    [IO.File]::WriteAllText("$smart/Save01.rvdata2",'new')
    $added=$smartScan.Invoke($null,@($smart,[string[]]@(),$learned,''))
    $hits=$results.GetValue($added)
    if ($hits.Count -ne 1 -or $hits[0].ToString() -notmatch '变化 1 个') {throw 'New RPG save missed'}
    'Windows smart detection, comparison, scoped memory and backup passed.'

    $bad="$work/broken.zip"
    $damaged=[IO.Compression.ZipFile]::Open($bad,'Create')
    try {
        foreach($name in 'bad.txt','good.txt'){
            $out=$damaged.CreateEntry($name,[IO.Compression.CompressionLevel]::NoCompression).Open()
            try { $out.Write([Text.Encoding]::ASCII.GetBytes('SAMPLE')) } finally {$out.Dispose()}
        }
    } finally {$damaged.Dispose()}
    $bytes=[IO.File]::ReadAllBytes($bad)
    $offset=[Text.Encoding]::ASCII.GetString($bytes).IndexOf('SAMPLE')
    if ($offset -lt 1){throw 'Fixture'}
    $bytes[$offset]=90
    [IO.File]::WriteAllBytes($bad,$bytes)
    $recovery=$reader.GetMethod('Recoverable',$static)
    $good=$recovery.Invoke($null,@($bad,'',$ct))
    if ($good.Count -ne 1 -or !$good.Contains('good.txt')){throw 'Damaged entry was accepted'}
    Assert-Rejected { $recovery.Invoke($null,@("$work/unsafe.zip",'',$ct)) }
    $java = "$PSScriptRoot/../android/src/cn/directunzip/mobile"
    & "$JdkDir/bin/javac.exe" -encoding UTF-8 -d $work "$java/ArchiveEngine.java" "$java/GamePlan.java" "$java/FilePreview.java" "$java/VideoEngine.java" "$java/GameIntegrity.java" "$PSScriptRoot/GameSmoke.java"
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
