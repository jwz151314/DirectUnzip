param(
    [Parameter(Mandatory)][string]$ReleaseRoot,
    [Parameter(Mandatory)][string]$Adb,
    [Parameter(Mandatory)][string]$Serial,
    [int]$AdbPort = 5037,
    [string]$PreviewDir
)

$ErrorActionPreference = 'Stop'
$localXml = [IO.Path]::GetTempFileName()
$remoteXml = '/sdcard/directunzip-layout-test.xml'
$remotePng = '/sdcard/directunzip-layout-test.png'

function Invoke-Android {
    & $Adb -P $AdbPort -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "adb command failed: $args" }
}

function Read-Screen {
    Invoke-Android shell uiautomator dump $remoteXml | Out-Null
    Invoke-Android pull $remoteXml $localXml | Out-Null
    [xml][IO.File]::ReadAllText($localXml)
}

function Assert-Labels([xml]$Screen, [string[]]$Names) {
    foreach ($name in $Names) {
        if (!$Screen.SelectSingleNode("//node[@text='$name']")) { throw "Missing Android control: $name" }
    }
}

function Tap-Label([xml]$Screen, [string]$Text) {
    $node = $Screen.SelectSingleNode("//node[@text='$Text' and @clickable='true']")
    if (!$node -or $node.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
        throw "Could not find the Android action: $Text"
    }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
    Invoke-Android shell input tap $x $y
}

function Save-Preview([string]$Name) {
    if (!$PreviewDir) { return }
    [IO.Directory]::CreateDirectory($PreviewDir) > $null
    Invoke-Android shell screencap -p $remotePng
    Invoke-Android pull $remotePng (Join-Path $PreviewDir $Name) | Out-Null
}

# UIAutomator reports only visible controls. Swipe inside the current page or
# dialog, leaving the persistent tabs and action buttons alone.
function Find-Labels([xml]$Screen,[string[]]$Names,[switch]$Up) {
    foreach($label in $Names) {
        for($step=0;$step -lt 10;$step++) {
            if ($Screen.SelectSingleNode("//node[@text='$label']")) {break}
            $view=$Screen.SelectSingleNode("//node[@class='android.widget.ScrollView' and @scrollable='true']")
            if (!$view -or $view.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {break}
            $x=[int](([int]$Matches[1]+[int]$Matches[3])/2)
            $top=[int]$Matches[2]
            $height=[int]$Matches[4]-$top
            $a=$top+[int]($height*.28)
            $b=$top+[int]($height*.72)
            if ($Up) {Invoke-Android shell input swipe $x $a $x $b 360 | Out-Null}
            else {Invoke-Android shell input swipe $x $b $x $a 360 | Out-Null}
            $next=Read-Screen
            if($next.OuterXml -eq $Screen.OuterXml) {break}
            $Screen=$next
        }
        Assert-Labels $Screen @($label)
    }
    return $Screen
}

try {
    $file='公用版/解读.apk'
    $app='cn.directunzip.publicapp'
    Invoke-Android install -r (Join-Path $ReleaseRoot $file)
    Invoke-Android shell am force-stop $app
    Invoke-Android shell am start -W -n "$app/cn.directunzip.mobile.MainActivity"

    $screen=Read-Screen
    Assert-Labels $screen @('解读','首页','游戏库','视频封装','任务中心','设置','开始解压','更换图片')
    if($screen.SelectSingleNode("//node[contains(@text,'公用版') or contains(@text,'离线')]")) {
        throw 'Unexpected edition badge on Android.'
    }
    Save-Preview 'android-public.png'
    Tap-Label $screen '任务中心'
    $tasks=Find-Labels (Read-Screen) @('任务队列','当前进度','添加文件','设置','首页')
    if($tasks.SelectSingleNode("//node[@text='暂停任务' or @text='取消任务']")){throw 'Idle task actions should be hidden'}
    Save-Preview 'android-tasks.png'
    Tap-Label $tasks '设置'
    $prefs=Find-Labels (Read-Screen) @('应用设置','主题颜色','背景与每日换图','游戏库')
    Save-Preview 'android-settings.png'
    $screen=Find-Labels $prefs @('存档管理','解压与存储','清理临时文件和断点','游戏库')
    Tap-Label $screen '游戏库'
    $library=Read-Screen
    $library=Find-Labels $library @('游戏资源库','更换图片','返回解压','首页')
    Tap-Label $library '首页'
    $screen=Find-Labels (Read-Screen) @('选择文件','批量解压','最近使用','打开压缩包','解压设置','选择目录','完整性检测','本地密码本','自动解压内层包','整理与历史','解压')
    if (!$screen.SelectSingleNode("//node[@text='解压' and @enabled='false']")) {
        throw 'Extraction should be disabled before selecting a file.'
    }
    foreach($action in '寻找解压码','分享解压码','分享系列码') {
        if($screen.SelectSingleNode("//node[@text='$action']")) { throw "Public app exposed $action" }
    }
    $screen=Find-Labels $screen @('整理与历史') -Up
    Tap-Label $screen '整理与历史'
    $tools=Find-Labels (Read-Screen) @('智能英文路径','智能目录整理','解压历史','清空历史','保存')
    Tap-Label $tools '取消'
    $screen=Find-Labels (Read-Screen) @('高级设置') -Up
    Tap-Label $screen '高级设置'
    $limits=Find-Labels (Read-Screen) @('内层累计上限（GiB）','解除容量限制，仍检查磁盘空间','普通内层包深度','同密码视频深度','解压模式','极速','稳定','智能','关于')
    $original=$limits.SelectSingleNode("//node[@class='android.widget.RadioButton' and @checked='true']").GetAttribute('text')
    foreach($choice in '稳定','智能','极速') {
        Tap-Label $limits $choice
        $limits=Read-Screen
        if (!$limits.SelectSingleNode("//node[starts-with(@text,'$($choice)模式')]")) {throw "Missing explanation for $choice"}
    }
    Tap-Label $limits $original
    Tap-Label $limits '保存'
    $screen=Find-Labels (Read-Screen) @('解读') -Up
    $mode=if ($screen.SelectSingleNode("//node[@text='深色模式']")) {'深色模式'} else {'浅色模式'}
    $reverse=if ($mode -eq '深色模式') {'浅色模式'} else {'深色模式'}
    Tap-Label $screen $mode
    $changed=Read-Screen
    Assert-Labels $changed @($reverse,'解读','开始解压','游戏库','视频封装')
    if ($changed.SelectSingleNode("//node[contains(@text,'公用版') or contains(@text,'离线')]")) {
        throw 'Android theme switch restored the edition badge.'
    }
    Save-Preview 'android-theme.png'
    Tap-Label $changed $reverse
    Tap-Label (Read-Screen) '视频封装'
    $dialog=Read-Screen
    Assert-Labels $dialog @('视频封装','封装内容','任务中心','首页','设置')
    Save-Preview 'android-video.png'
    $dialog=Find-Labels $dialog @('选择文件','选择文件夹','分别生成视频','清空来源','封面视频','选择封面 MP4','输出设置','完成后自动校验','估算大小与时间','选择保存位置')
    Invoke-Android shell input keyevent KEYCODE_BACK
    Assert-Labels (Read-Screen) @('首页','开始解压')
} finally {
    Remove-Item -LiteralPath $localXml -Force
    Invoke-Android shell rm -f $remoteXml $remotePng
}
'Android release layouts verified, including tab navigation and video setup.'
