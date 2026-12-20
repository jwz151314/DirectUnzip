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

try {
    & {
        $public = $true
        $file = '公用版/解读.apk'
        $app = 'cn.directunzip.publicapp'
        Invoke-Android install -r (Join-Path $ReleaseRoot $file)
        Invoke-Android shell am force-stop $app
        Invoke-Android shell am start -W -n "$app/cn.directunzip.mobile.MainActivity"

        $screen = Read-Screen
        Assert-Labels $screen @('解读', '游戏资源库', '工具与外观', '打开压缩包', '解压设置', '选择文件', '选择目录', '解压', '封装成视频', '批量解压', '自动解压内层包','完整性检测','本地密码本')
        if ($screen.SelectSingleNode("//node[contains(@text,'公用版') or contains(@text,'离线')]")) {
            throw 'Unexpected edition badge on Android.'
        }
        if (!$screen.SelectSingleNode("//node[@text='解压' and @enabled='false']")) {
            throw 'Extraction should be disabled before selecting a file.'
        }
        $sharing = @('寻找解压码', '分享解压码', '分享系列码')
        if ($public) {
            foreach ($action in $sharing) {
                if ($screen.SelectSingleNode("//node[@text='$action']")) { throw "Public app exposed $action" }
            }
            Save-Preview 'android-public.png'
            Tap-Label $screen '整理与历史'
            $tools = Read-Screen
            Assert-Labels $tools @('智能英文路径','智能目录整理','解压历史','清空历史','保存')
            Tap-Label $tools '取消'
            $screen = Read-Screen
            Tap-Label $screen '高级设置'
            $limits = Read-Screen
            Assert-Labels $limits @('内层累计上限（GiB）', '同密码视频深度', '普通内层包深度', '解除容量限制，仍检查磁盘空间', '解压模式', '极速', '稳定', '智能', '关于')
            $original = $limits.SelectSingleNode("//node[@class='android.widget.RadioButton' and @checked='true']").GetAttribute('text')
            foreach ($choice in @('稳定','智能','极速')) {
                Tap-Label $limits $choice
                $limits = Read-Screen
                if (!$limits.SelectSingleNode("//node[starts-with(@text,'$($choice)模式')]")) {
                    throw "Missing explanation for $choice"
                }
            }
            Tap-Label $limits $original
            Tap-Label $limits '保存'
            $screen = Read-Screen
        }
        $mode = if ($screen.SelectSingleNode("//node[@text='深色模式']")) { '深色模式' } else { '浅色模式' }
        $reverse = if ($mode -eq '深色模式') { '浅色模式' } else { '深色模式' }
        Tap-Label $screen $mode
        $changed = Read-Screen
        Assert-Labels $changed @($reverse, '解读', '打开压缩包', '解压设置')
        if ($changed.SelectSingleNode("//node[contains(@text,'公用版') or contains(@text,'离线')]")) {
            throw 'Android theme switch restored the edition badge.'
        }
        if ($public) { Save-Preview 'android-theme.png' }
        Tap-Label $changed $reverse
        $screen = Read-Screen
        Tap-Label $screen '封装成视频'
        $dialog = Read-Screen
        Assert-Labels $dialog @('封装成视频', '选择文件', '选择文件夹', '选择封面 MP4', '选择保存位置', '分别生成视频', '清空来源', '完成后自动校验','估算大小与时间')
        if ($public) { Save-Preview 'android-video.png' }
        Invoke-Android shell input keyevent KEYCODE_BACK
    }
} finally {
    Remove-Item -LiteralPath $localXml -Force
    Invoke-Android shell rm -f $remoteXml $remotePng
}
'Android release layouts verified on the offline package, including the video dialog.'
