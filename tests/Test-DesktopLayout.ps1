param(
    [Parameter(Mandatory)][string]$ReleaseRoot,
    [string]$PreviewDir
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms, System.Drawing, System.IO.Compression, System.IO.Compression.FileSystem
[Windows.Forms.Application]::EnableVisualStyles()
[Windows.Forms.Application]::SetCompatibleTextRenderingDefault($false)
$windowFlags = [Reflection.BindingFlags]'Instance,NonPublic'

function Get-Controls($Window) {
    foreach ($control in $Window.Controls) {
        $control
        Get-Controls $control
    }
}

function Assert-ControlsFit($Window, [string[]]$Labels) {
    $owner=$Window.FindForm()
    if ($owner -and $owner.GetType().FullName -eq 'DirectUnzip.MainForm') {
        $hostPanel=$owner.GetType().GetField('pages',$windowFlags).GetValue($owner)
        $deadline=[DateTime]::UtcNow.AddSeconds(3)
        while($hostPanel.Top -ne 0 -and [DateTime]::UtcNow -lt $deadline) {
            [Windows.Forms.Application]::DoEvents()
            Start-Sleep -Milliseconds 20
        }
        if ($hostPanel.Top -ne 0 -or $hostPanel.Size -ne $hostPanel.Parent.ClientSize) {throw 'Transition left an offset'}
    }
    $bounds = $Window.RectangleToScreen($Window.ClientRectangle)
    $controls = @(Get-Controls $Window | Where-Object Visible)
    foreach ($label in $Labels) {
        $control = $controls | Where-Object Text -CEQ $label | Select-Object -First 1
        if (!$control -or $control.Width -lt 24 -or $control.Height -lt 16) {
            throw "Missing or clipped control: $label"
        }
        $rectangle = $control.Parent.RectangleToScreen($control.Bounds)
        if (!$bounds.Contains($rectangle)) { throw "Control outside the window: $label" }
        $parent = $control.Parent
        while ($parent -ne $Window) {
            if (!$parent.RectangleToScreen($parent.ClientRectangle).Contains($rectangle)) {
                throw "Control outside its container: $label"
            }
            $parent = $parent.Parent
        }
    }
}

function Assert-PageArtwork($App) {
    $type=$App.GetType('DirectUnzip.PageArtwork',$true)
    $save=$type.GetMethod('Store',[Reflection.BindingFlags]'Static,NonPublic')
    $folder=[IO.Path]::Combine([IO.Path]::GetTempPath(),'jiedu-art-'+[guid]::NewGuid().ToString('N'))
    $homeImage=Join-Path $folder 'HomeScene.png'
    $library=Join-Path $folder 'LibraryScene.png'
    $a=[Drawing.Bitmap]::new(24,18)
    $b=[Drawing.Bitmap]::new(48,20)
    try {
        $save.Invoke($null,@($folder,'HomeScene',$a))
        $save.Invoke($null,@($folder,'LibraryScene',$b))
        $first=(Get-FileHash -LiteralPath $homeImage).Hash
        $second=(Get-FileHash -LiteralPath $library).Hash
        if($first -eq $second){throw 'Home and library images must be independent'}
        $save.Invoke($null,@($folder,'HomeScene',$b))
        if((Get-FileHash -LiteralPath $homeImage).Hash -ne $second){throw 'Home image not replaced'}
        $save.Invoke($null,@($folder,'HomeScene',$null))
        if([IO.File]::Exists($homeImage) -or (Get-FileHash -LiteralPath $library).Hash -ne $second){throw 'Unexpected library change on reset'}
        $save.Invoke($null,@($folder,'LibraryScene',$null))
        if([IO.File]::Exists($library)){throw 'Library image not reset'}
    } finally {
        $a.Dispose()
        $b.Dispose()
        if([IO.Directory]::Exists($folder)){
            [IO.File]::Delete($homeImage)
            [IO.File]::Delete($library)
            [IO.Directory]::Delete($folder)
        }
    }
}

function Test-WindowsDecoder([byte[]]$Data) {
    # Probe WPF directly so app errors cannot be mistaken for a missing system codec.
    $inputStream=[IO.MemoryStream]::new($Data,$false)
    try {
        $decoder=[Windows.Media.Imaging.BitmapDecoder]::Create($inputStream,
            [Windows.Media.Imaging.BitmapCreateOptions]::IgnoreColorProfile,
            [Windows.Media.Imaging.BitmapCacheOption]::OnLoad)
        return $decoder.Frames.Count -gt 0
    } catch [System.NotSupportedException] {
        return $false
    } finally {$inputStream.Dispose()}
}

function Assert-SelectionAndWebP($App) {
    Add-Type -AssemblyName PresentationCore
    $staticFlags=[Reflection.BindingFlags]'Static,NonPublic'
    if(Test-WindowsDecoder ([byte[]](1..48))){throw 'Unknown image format reported as supported'}
    $png=[Convert]::FromBase64String('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=')
    if(!(Test-WindowsDecoder $png)){throw 'Missing required PNG decoder'}
    $web=$App.GetType('DirectUnzip.WebPicture',$true)
    $bytes=[Convert]::FromBase64String('UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA')
    if(!$web.GetMethod('Matches',$staticFlags).Invoke($null,(,$bytes))){throw 'WebP header rejected'}
    if($web.GetMethod('Matches',$staticFlags).Invoke($null,(,[byte[]]@(1,2)))){throw 'Invalid WebP accepted'}
    $picture=$App.GetType('DirectUnzip.FilePreview',$true).GetMethod('Picture',$staticFlags)
    if(!$picture.Invoke($null,@('封面.WeBp')) -or $picture.Invoke($null,@('cover.webp.exe'))){throw 'WebP preview extension mismatch'}
    if(Test-WindowsDecoder $bytes) {
        $decoded=$web.GetMethod('Read',$staticFlags).Invoke($null,@($bytes,12000000,2048))
        if($decoded.Width -ne 1 -or $decoded.Height -ne 1){throw 'WebP decode mismatch'}
        $decoded.Dispose()
    } else {
        Write-Warning 'Windows WebP codec unavailable on this test host.'
    }
    $pic=[Drawing.Bitmap]::new(400,800)
    $g=[Drawing.Graphics]::FromImage($pic)
    $g.Clear([Drawing.Color]::Red)
    $g.FillRectangle([Drawing.Brushes]::Blue,0,400,400,400)
    $g.Dispose()
    $type=$App.GetType('DirectUnzip.PictureCrop',$true)
    $widget=$type.GetConstructors($windowFlags)[0].Invoke(@($pic,[single]2))
    $widget.Size=[Drawing.Size]::new(600,860)
    $widget.CreateControl()
    $src=$type.GetProperty('Source',$windowFlags)
    $frame=$type.GetProperty('Frame',$windowFlags)
    function Invoke-SelectionDrag([int]$x1,[int]$y1,[int]$x2,[int]$y2) {
        foreach($action in 'OnMouseDown','OnMouseMove','OnMouseUp'){
            $x=if($action -eq 'OnMouseDown'){$x1}else{$x2}
            $y=if($action -eq 'OnMouseDown'){$y1}else{$y2}
            $arg=[Windows.Forms.MouseEventArgs]::new([Windows.Forms.MouseButtons]::Left,1,$x,$y,0)
            $type.GetMethod($action,$windowFlags).Invoke($widget,@($arg))
        }
    }
    try {
        function Assert-Edges([double]$l,[double]$t,[double]$r,[double]$b) {
            $now=$frame.GetValue($widget)
            if([Math]::Abs($now.Left-$l) -gt .02 -or [Math]::Abs($now.Right-$r) -gt .02 -or
               [Math]::Abs($now.Top-$t) -gt .02 -or [Math]::Abs($now.Bottom-$b) -gt .02) {
                throw "Expected edges [$l, $t, $r, $b], received $now"
            }
        }
        $f=$frame.GetValue($widget)
        $l=$f.Left;$t=$f.Top;$r=$f.Right;$b=$f.Bottom
        Invoke-SelectionDrag $l 430 ($l+40) 450
        $l+=40
        Assert-Edges $l $t $r $b
        Invoke-SelectionDrag 300 $t 320 ($t+24)
        $t+=24
        Assert-Edges $l $t $r $b
        Invoke-SelectionDrag $r 430 ($r-64) 410
        $r-=64
        Assert-Edges $l $t $r $b
        Invoke-SelectionDrag 300 $b 290 ($b-50)
        $b-=50
        Assert-Edges $l $t $r $b
        Invoke-SelectionDrag $r $t ($r-27) ($t+16)
        $r-=27;$t+=16
        Assert-Edges $l $t $r $b
        $before=$src.GetValue($widget)
        $wheel=$type.GetMethod('OnMouseWheel',$windowFlags)
        $wheel.Invoke($widget,@([Windows.Forms.MouseEventArgs]::new([Windows.Forms.MouseButtons]::None,0,300,430,120)))
        Assert-Edges $l $t $r $b
        $after=$src.GetValue($widget)
        if($after.Width -ge $before.Width -or [Math]::Abs($after.Width*1.12-$before.Width) -gt .01){throw 'Zoom in failed'}
        $fraction=(300-$l)/($r-$l)
        if([Math]::Abs(($after.Left+$fraction*$after.Width)-($before.Left+$fraction*$before.Width)) -gt .01){throw 'Wheel anchor drifted'}
        $wheel.Invoke($widget,@([Windows.Forms.MouseEventArgs]::new([Windows.Forms.MouseButtons]::None,0,300,430,-120)))
        Assert-Edges $l $t $r $b
        if([Math]::Abs($src.GetValue($widget).Width-$before.Width) -gt .01){throw 'Zoom out failed'}
        $styleType=$App.GetType('DirectUnzip.PictureStyle',$true)
        $opts=$type.GetField('style',$windowFlags).GetValue($widget)
        $mode=$styleType.GetField('Mode',$windowFlags)
        $soft=$styleType.GetField('Soft',$windowFlags)
        $light=$styleType.GetField('Light',$windowFlags)
        if($mode.GetValue($opts) -ne 0 -or !$soft.GetValue($opts)){throw 'Blur and feather must be on by default'}
        $colors=@()
        foreach($m in 0,1,2,3) {
            $mode.SetValue($opts,[int]$m)
            $out=$type.GetMethod('Result',$windowFlags).Invoke($widget,$null)
            try {
                $sample=$out.GetPixel(5,3)
                $colors+=$sample
                "Mode $m : $sample"
                if([Math]::Abs($out.Width-2*$out.Height) -gt 1 -or
                    $out.GetPixel(5,45).R -lt 245 -or $out.GetPixel(5,$out.Height-46).B -lt 245){throw "Unexpected crop in mode $m"}
            } finally {$out.Dispose()}
        }
        if($colors[0].R -lt 120 -or $colors[0].R -ge $colors[1].R -or $colors[2].R -le 70 -or $colors[3].R -ne 10){
            throw "Extension modes did not match their intended output: $colors"
        }
        $mode.SetValue($opts,0)
        $light.SetValue($opts,25)
        $out=$type.GetMethod('Result',$windowFlags).Invoke($widget,$null)
        try {if($out.GetPixel(5,3).R -gt 80 -or $out.GetPixel(5,45).R -lt 245){throw 'Foreground brightness changed'}}
        finally {$out.Dispose()}
        $light.SetValue($opts,72)
        $blur=$styleType.GetField('Blur',$windowFlags)
        $probe=[Drawing.Bitmap]::new(320,160)
        $canvas=[Drawing.Graphics]::FromImage($probe)
        $paintMethod=$styleType.GetMethod('Paint',$windowFlags)
        $area=[Drawing.RectangleF]::new(0,0,400,800)
        $target=[Drawing.RectangleF]::new(0,0,320,160)
        try {
            $blur.SetValue($opts,0)
            $paintMethod.Invoke($opts,@($canvas,$pic,$area,$target))
            $sharp=$probe.GetPixel(10,65)
            $edge=$probe.GetPixel(122,40)
            $blur.SetValue($opts,95)
            $soft.SetValue($opts,$false)
            $paintMethod.Invoke($opts,@($canvas,$pic,$area,$target))
            if($probe.GetPixel(10,65).B -le $sharp.B+10){throw 'Blur control had no effect on the backdrop'}
            if($probe.GetPixel(122,40).R -le $edge.R+20){throw 'Feather toggle had no effect on the join'}
            $styleType.GetMethod('Shade',$staticFlags).Invoke($null,@($canvas,[Drawing.Rectangle]::new(0,0,320,160)))
            if($probe.GetPixel(12,20).R -ge $probe.GetPixel(308,20).R){throw 'No gradient behind header text'}
        } finally { $canvas.Dispose();$probe.Dispose() }
        $blur.SetValue($opts,55);$soft.SetValue($opts,$true)
        $encoded=$styleType.GetMethod('Encode',$windowFlags).Invoke($opts,$null)
        $readStyle=$styleType.GetMethod('Parse',$staticFlags).Invoke($null,@($encoded))
        if($styleType.GetMethod('Encode',$windowFlags).Invoke($readStyle,$null) -cne $encoded){throw 'Style roundtrip failed'}
        $old=[Drawing.Bitmap]::new(80,60)
        $paint=[Drawing.Graphics]::FromImage($old)
        try {
            $paint.Clear([Drawing.Color]::FromArgb(10,11,15))
            $paint.FillRectangle([Drawing.Brushes]::White,10,0,60,60)
            $bounds=$styleType.GetMethod('LegacyBounds',$staticFlags)
            if($bounds.Invoke($null,@($old)).Width -ne 60){throw 'Paired legacy bars not detected'}
            $paint.FillRectangle([Drawing.Brushes]::Red,3,0,1,1)
            if($bounds.Invoke($null,@($old)).Width -ne 80){throw 'Non-uniform edge was removed'}
        } finally {$paint.Dispose();$old.Dispose()}
        Invoke-SelectionDrag $l 430 ($r+100) 430
        if($frame.GetValue($widget).Width -lt 31 -or [Math]::Abs($frame.GetValue($widget).Right-$r) -gt .02){throw 'Edge crossed its opposite'}
        $type.GetMethod('Center',$windowFlags).Invoke($widget,@($false))
        Invoke-SelectionDrag 300 430 300 340
        $initial=$src.GetValue($widget)
        if($initial.Top -ge 250){throw 'Selection did not move'}
        $f=$frame.GetValue($widget)
        Invoke-SelectionDrag $f.Right $f.Bottom ($f.Left+$f.Width/2) ($f.Top+$f.Height/2)
        $r=$src.GetValue($widget)
        if([Math]::Abs($r.Width-200) -gt 2 -or [Math]::Abs($r.Top-$initial.Top) -gt 1){throw "Corner resize moved anchor $r"}
        Invoke-SelectionDrag 130 600 330 700
        if($src.GetValue($widget).Top -lt 500){throw 'Drawing a new selection failed'}
        $type.GetMethod('Center',$windowFlags).Invoke($widget,@($true))
        $out=$type.GetMethod('Result',$windowFlags).Invoke($widget,$null)
        try {
            if($out.Width -ne 1600 -or $out.Height -ne 800 -or $out.GetPixel(800,20).R -lt 245 -or
               $out.GetPixel(800,780).B -lt 245 -or $out.GetPixel(40,20).R -lt 115){throw 'Fit or backdrop mismatch'}
        } finally {$out.Dispose()}
        Invoke-SelectionDrag 300 430 330 430
        if($src.GetValue($widget).Left -ge -600){throw 'Zoomed out image moved against the pointer'}
        $type.GetMethod('SetZoom',$windowFlags).Invoke($widget,@(1))
        $out=$type.GetMethod('Result',$windowFlags).Invoke($widget,$null)
        try {
            if($out.Width -ne 1920 -or $out.Height -ne 960 -or $src.GetValue($widget).Width -ne 8000){throw 'Minimum zoom not bounded'}
        } finally {$out.Dispose()}
        $type.GetMethod('SetZoom',$windowFlags).Invoke($widget,@(900))
        if($src.GetValue($widget).Width -ne 50){throw 'Maximum zoom not bounded'}
        $type.GetMethod('Center',$windowFlags).Invoke($widget,@($false))
        if($src.GetValue($widget).Top -ne 300){throw 'Center reset failed'}
    } finally {$widget.Dispose();$pic.Dispose()}
}

function Get-HomeGeometry($Form) {
    $nav=$Form.GetType().GetField('navigation',$windowFlags).GetValue($Form)
    $page=$Form.GetType().GetField('startPage',$windowFlags).GetValue($Form)
    $buttons=@($nav)+@(Get-Controls $page | Where-Object {$_ -is [Windows.Forms.Button]})
    $layout=foreach($b in $buttons){$b.RectangleToScreen($b.ClientRectangle).ToString()}
    return "$($Form.WindowState) $($Form.Bounds) $($Form.ClientSize) $($Form.DeviceDpi) $layout"
}

function Assert-EditorGeometry($App,$Form,$Expected) {
    # Exercise the real modal editor without touching the user's saved images.
    $edit=$App.GetType('DirectUnzip.PictureCrop',$true).GetMethod('Edit',[Reflection.BindingFlags]'Static,NonPublic')
    $sample=[Drawing.Bitmap]::new(360,560)
    $timer=[Windows.Forms.Timer]::new()
    $timer.Interval=40
    $check=@{during=$null;apply=$false}
    $timer.Add_Tick({
        $dialog=[Windows.Forms.Application]::OpenForms | Where-Object Modal | Select-Object -First 1
        if(!$dialog){return}
        $timer.Stop()
        try {
            $check.during=Get-HomeGeometry $Form
            if($check.apply){$dialog.AcceptButton.PerformClick()}else{$dialog.CancelButton.PerformClick()}
        } finally {if($dialog.Visible){$dialog.Close()}}
    })
    try {
        foreach($apply in $false,$true){
            $check.during=$null
            $check.apply=$apply
            $timer.Start()
            $result=$edit.Invoke($null,@($Form,$sample,[single]2.6,'HomeScene',$false))
            try {
                if($apply -ne ($null -ne $result)){throw 'Unexpected editor action'}
                if($check.during -ne $Expected -or (Get-HomeGeometry $Form) -ne $Expected){
                    throw "Image editor changed window or button geometry (apply=$apply)"
                }
            } finally {if($result){$result.Dispose()}}
        }
    } finally {$timer.Dispose();$sample.Dispose()}
}

function Assert-WallpaperAndCrop($App,$Form) {
    # The test host is PowerShell. WPF checks the entry assembly of the shipped app.
    if(!($App.GetCustomAttributesData() | Where-Object {$_.AttributeType.FullName -eq 'System.Windows.Media.DisableDpiAwarenessAttribute'})){
        throw 'WebP decoding could change WinForms DPI awareness at runtime'
    }
    $geometry=Get-HomeGeometry $Form
    Assert-SelectionAndWebP $App
    if((Get-HomeGeometry $Form) -ne $geometry){throw 'Image decoding changed the window or button geometry'}
    Assert-EditorGeometry $App $Form $geometry
    $crop=$App.GetType('DirectUnzip.PictureCrop',$true).GetMethod('Crop',[Reflection.BindingFlags]'Static,NonPublic')
    $r=$crop.Invoke($null,@(800,400,[single]1,[single]2,[single]2,[single]-1))
    if($r.Width -ne 200 -or $r.Height -ne 200 -or $r.X -ne 600 -or $r.Y -ne 0){throw "Invalid crop $r"}
    $r=$crop.Invoke($null,@(400,800,[single]2,[single]1,[single]0.5,[single]0.5))
    if($r.Width -ne 400 -or $r.Height -ne 200 -or $r.Y -ne 300){throw 'Portrait crop not centered'}
    $hostPanel=$Form.GetType().GetField('pages',$windowFlags).GetValue($Form)
    $wall=$hostPanel.GetType().GetProperty('Wallpaper',$windowFlags)
    $old=$wall.GetValue($hostPanel)
    $paper=[Drawing.Bitmap]::new(80,60)
    $brush=[Drawing.Graphics]::FromImage($paper)
    $page=$Form.GetType().GetField('startPage',$windowFlags).GetValue($Form)
    $screen=[Drawing.Bitmap]::new($page.Width,$page.Height)
    try {
        $layer=$hostPanel.GetType().GetField('backdrop',$windowFlags).GetValue($hostPanel)
        $cache=$layer.GetType().GetField('pixels',$windowFlags)
        $last=$null
        foreach($color in [Drawing.Color]::Red,[Drawing.Color]::Blue) {
            $brush.Clear($color)
            $wall.SetValue($hostPanel,$paper)
            $page.DrawToBitmap($screen,$page.ClientRectangle)
            $frame=$cache.GetValue($layer)
            if(!$frame -or [object]::ReferenceEquals($last,$frame)){throw 'Wallpaper not refreshed'}
            $page.DrawToBitmap($screen,$page.ClientRectangle)
            if(![object]::ReferenceEquals($frame,$cache.GetValue($layer))){throw 'Repeated paint regenerated wallpaper'}
            if((Get-HomeGeometry $Form) -ne $geometry){throw 'Wallpaper change moved the window or buttons'}
            $last=$frame
            $point=$screen.GetPixel(8,8)
            if(($color.R -gt 0 -and $point.R -le $point.B) -or ($color.B -gt 0 -and $point.B -le $point.R)) {
                throw "Page wallpaper is covered or stale ($point)"
            }
        }
    } finally {
        $wall.SetValue($hostPanel,$old)
        $screen.Dispose()
        $brush.Dispose()
        $paper.Dispose()
        $hostPanel.Invalidate($true)
    }
}

# Compare exposed button and card pixels to the background at the same coordinates.
# A solid theme swatch would miss a misplaced image or a stale wallpaper.
function Assert-ImageCorners($App,$Form) {
    $static=[Reflection.BindingFlags]'Static,NonPublic'
    $palette=$App.GetType('DirectUnzip.AppTheme',$true)
    $theme=$palette.GetMethod('ApplyMode',$static)
    $dark=$palette.GetField('Dark',$static).GetValue($null)
    $pages=$Form.GetType().GetField('pages',$windowFlags).GetValue($Form)
    $wall=$pages.GetType().GetProperty('Wallpaper',$windowFlags)
    $original=$wall.GetValue($pages)
    $page=$Form.GetType().GetField('startPage',$windowFlags).GetValue($Form)
    $controls=@(Get-Controls $page)
    $hero=$controls | Where-Object {$_.GetType().Name -eq 'ScenePanel'} | Select-Object -First 1
    $remote=$hero.GetType().GetField('remote',$windowFlags)
    $previous=$remote.GetValue($hero)
    $paper=[Drawing.Bitmap]::new(480,320)
    $clean=[Drawing.Bitmap]::new($pages.Width,$pages.Height)
    $card=[Drawing.Bitmap]::new($hero.Width,$hero.Height)
    $buttons=@($controls | Where-Object {$_.Text -in @('选择文件','批量解压','新建压缩包','查看全部','更换图片','切换明暗')})
    if($buttons.Count -ne 6){throw 'Missing home buttons for corner checks'}
    function Assert-Corners($control,$area,$reference,$label) {
        $at=$area.PointToClient($control.PointToScreen([Drawing.Point]::Empty))
        $shot=[Drawing.Bitmap]::new($control.Width,$control.Height)
        try {
            $control.DrawToBitmap($shot,$control.ClientRectangle)
            foreach($x in 0,($shot.Width-1)){
                foreach($y in 0,($shot.Height-1)){
                    $expected=$reference.GetPixel(($at.X+$x),($at.Y+$y))
                    $pixel=$shot.GetPixel($x,$y)
                    if([Math]::Abs($expected.R-$pixel.R) -gt 3 -or [Math]::Abs($expected.G-$pixel.G) -gt 3 -or
                       [Math]::Abs($expected.B-$pixel.B) -gt 3) {
                        throw "$label corner ($x,$y) is $pixel instead of $expected"
                    }
                }
            }
        } finally {$shot.Dispose()}
    }
    try {
        $wall.SetValue($pages,$paper)
        $remote.SetValue($hero,$paper)
        foreach($night in $false,$true) {
            $theme.Invoke($null,@($Form,$night))
            $g=[Drawing.Graphics]::FromImage($paper)
            $gradient=[Drawing.Drawing2D.LinearGradientBrush]::new([Drawing.Rectangle]::new(0,0,480,320),
                [Drawing.Color]::LightSeaGreen,[Drawing.Color]::LightPink,[single]27)
            try {$g.FillRectangle($gradient,0,0,480,320)} finally {$gradient.Dispose();$g.Dispose()}
            $paper.Tag=if($night){[Activator]::CreateInstance($App.GetType('DirectUnzip.PictureStyle',$true),$true)}else{$null}
            foreach($pair in @(@($pages,$clean),@($hero,$card))) {
                $parent=$pair[0]
                $g=[Drawing.Graphics]::FromImage($pair[1])
                $argsPaint=[Windows.Forms.PaintEventArgs]::new($g,$parent.ClientRectangle)
                try {$parent.GetType().GetMethod('OnPaintBackground',$windowFlags).Invoke($parent,@($argsPaint))}
                finally {$argsPaint.Dispose();$g.Dispose()}
            }
            Assert-Corners $hero $pages $clean 'Home banner'
            foreach($tile in $controls | Where-Object {$_.GetType().Name -eq 'RoundedPanel'}) {
                Assert-Corners $tile $pages $clean 'Home card'
            }
            foreach($button in $buttons) {
                $enabled=$button.Enabled
                $animate=$button.GetType().GetMethod('Animate',$windowFlags)
                try {
                    foreach($state in 'normal','hover','pressed','disabled') {
                        $button.Enabled=$state -ne 'disabled'
                        if($button.Enabled){$animate.Invoke($button,@(($state -ne 'normal'),($state -eq 'pressed')))}
                        $label="$($button.Text) $state"
                        if($hero.Contains($button)){Assert-Corners $button $hero $card $label}
                        else {Assert-Corners $button $pages $clean $label}
                    }
                } finally {$button.Enabled=$enabled}
            }
        }
    } finally {
        $wall.SetValue($pages,$original)
        $remote.SetValue($hero,$previous)
        $theme.Invoke($null,@($Form,$dark))
        $pages.Invalidate($true)
        $paper.Dispose();$clean.Dispose();$card.Dispose()
    }
    'Light and dark home buttons, banner and cards match their wallpaper at all corners.'
}

function Assert-SceneRefresh($App, $Owner) {
    # Only inject local fixture paths. Do not change the user's wallpaper preferences.
    $type=$App.GetType('DirectUnzip.ScenePanel',$true)
    $old=(Resolve-Path "$ReleaseRoot/../android/res/drawable-nodpi/night.png").Path
    $new=(Resolve-Path "$ReleaseRoot/../android/res/drawable-nodpi/jiedu.png").Path
    $panel=$type.GetConstructors($windowFlags)[0].Invoke(@(1,$old))
    try {
        $Owner.Controls.Add($panel)
        $panel.BringToFront()
        $image=$type.GetField('fallback',$windowFlags)
        $before=$image.GetValue($panel)
        if(!$before){throw 'Missing local scene'}
        $panel.Visible=$false
        $type.GetField('custom',$windowFlags).SetValue($panel,$new)
        $type.GetMethod('RefreshScene',$windowFlags).Invoke($panel,@())
        $panel.Visible=$true
        $after=$image.GetValue($panel)
        if(!$after -or [object]::ReferenceEquals($before,$after) -or $after.Width -ne $after.Height) {
            throw 'Hidden scene retained its previous artwork'
        }
        $type.GetMethod('RefreshScene',$windowFlags).Invoke($panel,@())
        if(![object]::ReferenceEquals($after,$image.GetValue($panel))){throw 'Unchanged artwork was reloaded'}
    } finally {$panel.Dispose()}
}

function Assert-SettingsTheme($Form, $Palette) {
    $flags = [Reflection.BindingFlags]'Static,NonPublic'
    $surface = $Palette.GetProperty('Surface',$flags).GetValue($null,$null).ToArgb()
    $field = $Palette.GetProperty('Field',$flags).GetValue($null,$null).ToArgb()
    $controls = @(Get-Controls $Form | Where-Object Visible)
    foreach ($label in '高级设置','整理与历史','完整性检测','本地密码本') {
        $button = $controls | Where-Object Text -CEQ $label | Select-Object -First 1
        if (!$button) { throw "Missing tool button $label" }
        $bitmap = [Drawing.Bitmap]::new($button.Width,$button.Height)
        $enabled = $button.Enabled
        try {
            foreach ($state in 'normal','pressed','disabled') {
                $button.Enabled = $state -ne 'disabled'
                if ($state -eq 'pressed') {
                    $key = [Windows.Forms.KeyEventArgs]::new([Windows.Forms.Keys]::Space)
                    $button.GetType().GetMethod('OnKeyDown',$windowFlags).Invoke($button,@($key))
                }
                $button.DrawToBitmap($bitmap,$button.ClientRectangle)
                foreach ($x in 0,1,($bitmap.Width-1)) {
                    foreach ($y in 0,1,($bitmap.Height-1)) {
                        if ($bitmap.GetPixel($x,$y).ToArgb() -ne $surface) {
                            throw "Exposed corner on $label ($state) at $x,$y"
                        }
                    }
                }
            }
        } finally { $button.Enabled = $enabled; $bitmap.Dispose() }
    }
    if (![Windows.Forms.SystemInformation]::HighContrast) {
        foreach ($label in '显示密码','自动解压内层包（视频沿用本次解压码）') {
            $check = $controls | Where-Object Text -CEQ $label | Select-Object -First 1
            if (!$check) { throw "Missing check box $label" }
            $bitmap = [Drawing.Bitmap]::new($check.Width,$check.Height)
            $checked = $check.Checked
            try {
                # Simulate a recycled paint buffer containing pixels from the previous control.
                $paint = $check.GetType().GetMethod('OnPaint',$windowFlags)
                foreach ($state in $true,$false) {
                    $check.Checked = $state
                    $graphics = [Drawing.Graphics]::FromImage($bitmap)
                    $paintArgs = [Windows.Forms.PaintEventArgs]::new($graphics,$check.ClientRectangle)
                    try {
                        $graphics.Clear([Drawing.Color]::Magenta)
                        $paint.Invoke($check,@($paintArgs))
                    } finally { $paintArgs.Dispose(); $graphics.Dispose() }
                    if ($bitmap.GetPixel(0,0).ToArgb() -ne $surface) {
                        throw "Previous frame visible underneath $label (checked=$state)"
                    }
                    for ($y = 0; $y -lt $bitmap.Height; $y++) {
                        for ($x = 0; $x -lt $bitmap.Width; $x++) {
                            if ($bitmap.GetPixel($x,$y).ToArgb() -eq [Drawing.Color]::Magenta.ToArgb()) {
                                throw "Stale pixel under $label at $x,$y"
                            }
                        }
                    }
                }
                $check.DrawToBitmap($bitmap,$check.ClientRectangle)
                $center = [int](8*$check.DeviceDpi/96)
                if ($bitmap.GetPixel($center,[int]($check.Height/2)).ToArgb() -ne $field) {
                    throw "Check box does not use the field colour on $label"
                }
            } finally { $check.Checked = $checked; $bitmap.Dispose() }
        }
    }
}

function Save-Preview($Window, [string]$Name) {
    if (!$PreviewDir) { return }
    [IO.Directory]::CreateDirectory($PreviewDir) > $null
    $bitmap = [Drawing.Bitmap]::new($Window.Width, $Window.Height)
    try {
        $Window.DrawToBitmap($bitmap, [Drawing.Rectangle]::new(0, 0, $bitmap.Width, $bitmap.Height))
        $bitmap.Save((Join-Path $PreviewDir $Name), [Drawing.Imaging.ImageFormat]::Png)
    } finally { $bitmap.Dispose() }
}

function Wait-ClientTask($Task) {
    $deadline = [DateTime]::UtcNow.AddSeconds(20)
    while (!$Task.IsCompleted -and [DateTime]::UtcNow -lt $deadline) {
        [Windows.Forms.Application]::DoEvents()
        Start-Sleep -Milliseconds 20
    }
    if (!$Task.IsCompleted) { throw 'Timed out waiting for video packaging.' }
    $Task.GetAwaiter().GetResult() > $null
}

function Assert-CodeFeedback($App,$Form) {
    $root=Join-Path ([IO.Path]::GetTempPath()) ('du-code-feedback-'+[guid]::NewGuid().ToString('N'))
    $null=[IO.Directory]::CreateDirectory($root)
    $static=[Reflection.BindingFlags]'Static,NonPublic'
    $type=$Form.GetType()
    $timer=[Windows.Forms.Timer]::new()
    $timer.Interval=50
    $prompts=@{count=0;caption='';button=''}
    $timer.Add_Tick({
        $dialog=[Windows.Forms.Application]::OpenForms | Where-Object Modal | Select-Object -First 1
        if(!$dialog){return}
        $prompts.count++
        $prompts.caption=$dialog.Text
        $prompts.button=$dialog.AcceptButton.Text
        if($dialog.AcceptButton){$dialog.AcceptButton.PerformClick()}else{$dialog.Close()}
    })
    # PowerShell can restore its default context after each DoEvents call.
    # Dispatch each asynchronous UI operation just like a WinForms click.
    $uiContext=[Windows.Forms.WindowsFormsSynchronizationContext]::new()
    $oldContext=[Threading.SynchronizationContext]::Current
    $queue=$null
    try {
        $cover=Join-Path $root 'cover.mp4'
        $sample=Join-Path $root 'sample.txt'
        $movie=Join-Path $root 'protected.mp4'
        $hex='000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400'
        [IO.File]::WriteAllBytes($cover,[byte[]]($hex -split '(..)' | Where-Object {$_} | ForEach-Object {[Convert]::ToByte($_,16)}))
        [IO.File]::WriteAllText($sample,'sample text')
        $pack=$App.GetType('DirectUnzip.EncryptedVideoWriter',$true).GetMethod('Create',$static)
        $null=$pack.Invoke($null,@($sample.PSObject.BaseObject,$cover.PSObject.BaseObject,$movie.PSObject.BaseObject,'fixture-only',[Progress[int]]::new(),[Threading.CancellationToken]::None))
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($type.GetMethod('LoadFile',$windowFlags).Invoke($Form,@($movie.PSObject.BaseObject)))
        $inputBox=$type.GetField('password',$windowFlags).GetValue($Form)
        $mask=$type.GetField('showPassword',$windowFlags).GetValue($Form)
        $label=$type.GetField('status',$windowFlags).GetValue($Form)
        $extract=$type.GetMethod('ExtractFile',$windowFlags)
        $verify=$type.GetMethod('CheckArchive',$windowFlags)
        $timer.Start()
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($extract.Invoke($Form,@()))
        if($prompts.count -or $label.Text -notlike '请输入*'){throw 'Missing code treated as rejected'}
        $inputBox.Text='incorrect-secret'
        $mask.Checked=$true
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($extract.Invoke($Form,@()))
        if($prompts.count -ne 1 -or $prompts.caption -ne '解压码错误' -or $prompts.button -ne '重新输入' -or
            $label.Text -notlike '解压码错误*' -or $label.Text.Contains($inputBox.Text) -or $mask.Checked -or
            $inputBox.SelectionLength -ne $inputBox.TextLength -or !$inputBox.Enabled){throw "Missing extraction retry prompt: $($label.Text)"}
        if(Get-ChildItem -LiteralPath $root -Directory -Force){throw 'Failed extraction published output'}
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($verify.Invoke($Form,@('verify')))
        if($prompts.count -ne 2){throw 'Missing integrity verification prompt'}
        $inputBox.Text='fixture-only'
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($verify.Invoke($Form,@('verify')))
        if($prompts.count -ne 2 -or $label.Text -notlike '整包检测通过*'){throw 'Could not retry with correct code'}

        $batch=$App.GetType('DirectUnzip.BatchDialog',$true)
        $queue=$batch.GetConstructors($windowFlags)[0].Invoke(@([string[]]@($movie),$root.PSObject.BaseObject))
        $Form.Controls.Add($queue)
        $queue.BringToFront()
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($batch.GetMethod('Run',$windowFlags).Invoke($queue,@($null,$null)))
        $list=$batch.GetField('list',$windowFlags).GetValue($queue)
        if($list.Items[0].SubItems[1].Text -ne '等待解压码'){throw 'Batch should wait for input'}
        $list.Items[0].Selected=$true
        $batch.GetField('code',$windowFlags).GetValue($queue).Text='incorrect-secret'
        [Threading.SynchronizationContext]::SetSynchronizationContext($uiContext)
        Wait-ClientTask ($batch.GetMethod('RetrySelected',$windowFlags).Invoke($queue,@()))
        $summary=$batch.GetField('status',$windowFlags).GetValue($queue).Text
        if($prompts.count -ne 3 -or $list.Items[0].SubItems[1].Text -ne '解压码错误' -or
            !$summary.Contains('解压码错误 1 项') -or !$batch.GetField('retry',$windowFlags).GetValue($queue).Enabled){
            throw "Wrong batch retry state: $summary"
        }
        'Encrypted MP4 prompts verified for extraction, verification, re-entry and batch retry.'
    } finally {
        [Threading.SynchronizationContext]::SetSynchronizationContext($oldContext)
        # WinForms shares its marshaling control with later tests on this thread.
        $timer.Dispose()
        if($queue){$queue.Dispose()}
        $type.GetMethod('ResetArchive',$windowFlags).Invoke($Form,@())
        $type.GetMethod('UpdateControls',$windowFlags).Invoke($Form,@())
        $dir=Get-Item -LiteralPath $root
        if ($dir.Parent.FullName -eq [IO.Path]::GetTempPath().TrimEnd('\') -and
            $dir.Name -match '^du-code-feedback-[0-9a-f]{32}$' -and !($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $dir.FullName -Recurse -Force
        }
    }
}

function Assert-ExtractionPhases($App, $Meter, $PhaseLog) {
    $root = Join-Path ([IO.Path]::GetTempPath()) ('directunzip-progress-' + [guid]::NewGuid().ToString('N'))
    $static = [Reflection.BindingFlags]'Static,NonPublic'
    $policy = $App.GetType('DirectUnzip.PublicTransfers', $true)
    $settings = $policy.GetField('Current', $static)
    $saved = $settings.GetValue($null)
    [IO.Directory]::CreateDirectory($root) > $null
    try {
        $stable = [Activator]::CreateInstance($policy, $true)
        $policy.GetField('Mode', $windowFlags).SetValue($stable,1)
        $settings.SetValue($null, $stable)
        $path = Join-Path $root 'progress.zip'
        $archive = [IO.Compression.ZipFile]::Open($path, 'Create')
        try {
            $entry = $archive.CreateEntry('large.bin').Open()
            try { $entry.Write([byte[]]::new(9MB),0,9MB) } finally { $entry.Dispose() }
            $entry = $archive.CreateEntry('tail.bin').Open()
            try { $entry.WriteByte(42) } finally { $entry.Dispose() }
        } finally { $archive.Dispose() }
        $phaseLog.Clear()
        $extract = $App.GetType('DirectUnzip.ArchiveReader', $true).GetMethod('Extract', $static)
        $result = $extract.Invoke($null, @($path.PSObject.BaseObject,$root.PSObject.BaseObject,'',$meter,[Threading.CancellationToken]::None))
        [Windows.Forms.Application]::DoEvents()
        $trace = $phaseLog -join '|'
        if ($trace -notmatch '^解压 .*最终写入 0%.*最终写入 [1-9][0-9]?%.*正在保存.*解压 .*\|done$' -or
            ($phaseLog -match '^最终写入 0%').Count -ne 1 -or
            [IO.File]::ReadAllBytes((Join-Path $result 'tail.bin'))[0] -ne 42) {
            throw "Unexpected multi-file extraction phases: $trace"
        }
    } finally {
        $settings.SetValue($null, $saved)
        $dir = Get-Item -LiteralPath $root
        if ($dir.Parent.FullName -eq [IO.Path]::GetTempPath().TrimEnd('\') -and
            $dir.Name -match '^directunzip-progress-[0-9a-f]{32}$' -and !($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $dir.FullName -Recurse -Force
        }
    }
}

function Assert-WorkspaceTools($App, $Form, $Archive, $WindowFlags) {
    $static=[Reflection.BindingFlags]'Static,NonPublic'
    $game=$App.GetType('DirectUnzip.GameTools',$true)
    foreach($example in @{'0xc000007b'='32 位'; '0xc0000135'='依赖库'; 'msvcp140.dll'='VC\+\+'; 'd3d11.dll'='DirectX'; '0xc0000005'='内存'; 'other'='无法确定'}.GetEnumerator()) {
        if ($game.GetMethod('Diagnosis',$static).Invoke($null,@($example.Key.ToString())) -notmatch $example.Value) {throw "Diagnostic mismatch for $($example.Key)"}
    }
    $report=$game.GetMethod('Components',$static).Invoke($null,@())
    if ($report -notmatch 'd3d11.dll' -or $report -notmatch 'vcruntime140.dll') {throw 'Component inventory missing'}
    $registry='Software\DirectUnzip-Test-'+[Guid]::NewGuid().ToString('N')
    $user=[Microsoft.Win32.Registry]::CurrentUser.CreateSubKey($registry)
    try {
        $shell=$game.GetMethod('ConfigureMenu',$static)
        $shell.Invoke($null,@($user,$true))
        $key='Software\Classes\*\shell\DirectUnzipPublic'
        $command=$user.OpenSubKey($key+'\command')
        try {
            if ($command.GetValue('') -cne ('"'+[Windows.Forms.Application]::ExecutablePath+'" --extract "%1"')) {throw 'Unquoted shell command'}
        } finally { $command.Dispose() }
        $shell.Invoke($null,@($user,$false))
        if ($user.OpenSubKey($key)) { throw 'Menu not removed' }
    } finally {
        $user.Dispose()
        [Microsoft.Win32.Registry]::CurrentUser.DeleteSubKeyTree($registry,$false)
    }

    $formType=$Form.GetType()
    $formType.GetMethod('ShowFloat',$WindowFlags).Invoke($Form,@())
    $window=$formType.GetField('floating',$WindowFlags).GetValue($Form)
    try {
        $window.Location=$Form.Location
        $formType.GetField('progress',$WindowFlags).GetValue($Form).Value=37
        $formType.GetMethod('SetStatus',$WindowFlags).Invoke($Form,@('test 37%',$false))
        if (!$window.TopMost -or $formType.GetField('miniBar',$WindowFlags).GetValue($Form).Value -ne 37 -or
            $formType.GetField('miniText',$WindowFlags).GetValue($Form).Text -ne 'test 37%') {throw 'Floating progress did not follow main form'}
    } finally { $window.Close() }
    if ($formType.GetField('floating',$WindowFlags).GetValue($Form)) {throw 'Floating window left behind'}

    $root=[IO.Path]::GetTempPath().TrimEnd('\')
    $work=[IO.Directory]::CreateDirectory((Join-Path $root ('du-tools-'+[Guid]::NewGuid().ToString('N')))).FullName
    $policy=$App.GetType('DirectUnzip.PublicTransfers',$true)
    $cache=$policy.GetField('Cache',$static)
    $old=$cache.GetValue($null)
    $settings=$App.GetType('DirectUnzip.GameSettings',$true)
    $current=$settings.GetField('Current',$static).GetValue($null)
    $remember=$settings.GetField('Remember',$WindowFlags)
    $history=$remember.GetValue($current)
    try {
        $cache.SetValue($null,$work)
        if ($cache.GetValue($null) -ne $work) {throw 'Temp isolation failed'}
        # A local fixture writes one save relative to its working directory.
        $lib=$app.GetType('DirectUnzip.GameLibrary',$true)
        $fixture=[IO.Directory]::CreateDirectory("$work\fixture game").FullName
        $dest=[IO.Directory]::CreateDirectory("$work\backups").FullName
        $slot=[IO.Directory]::CreateDirectory("$fixture\save").FullName
        $program="$fixture\game_cn.exe"
        [IO.File]::WriteAllText("$slot\one.sav",'before')
        [IO.File]::WriteAllText("$work\game.cs",'using System.IO; class Game {static void Main(){System.Threading.Thread.Sleep(1100);File.WriteAllText(@"save\one.sav","after");}}')
        & "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /target:winexe "/out:$program" "$work\game.cs"
        if($LASTEXITCODE) {throw 'Fixture compile failed'}
        foreach($fake in 'game.exe','cover.png','poster.jpg') {[IO.File]::WriteAllText("$fixture\$fake",'fixture')}
        [IO.File]::WriteAllText("$work\setup.exe",'fixture')
        foreach($fake in '补丁＆附件/test/BGI.exe','tools/Bandizip X64.exe','游戏/patches/start.exe','WinRAR/tool.exe') {
            $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$work/$fake"))
            [IO.File]::WriteAllText("$work/$fake",'fixture')
        }
        if($lib.GetMethod('Suggest',$static).Invoke($null,@($fixture)) -ne 'game_cn.exe') {throw 'Launcher suggestion'}
        $found=$lib.GetMethod('Scan',$static).Invoke($null,@($work))
        $candidates=$found.GetType().GetField('Games',$windowFlags).GetValue($found)
        if($candidates.Count -ne 1 -or $candidates[$fixture] -ne $program) {throw 'Candidate scan or launcher selection'}
        $detect=$lib.GetMethod('Detect',$static)
        $nested=[IO.Directory]::CreateDirectory("$work\library\visual novel\bin").FullName
        foreach($aux in 'install.exe','unins000.exe','UnityCrashHandler64.exe','tools\helper.exe','vc_redist.x86.exe','setup_cn.exe') {
            $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName("$work\library\$aux"))
            [IO.File]::WriteAllText("$work\library\$aux",'fixture')
        }
        if($detect.Invoke($null,@("$work\library")).Length -ne 0){throw 'Utility mistaken for a game'}
        foreach($exe in 'saclet.exe','saclet_cn.exe') {[IO.File]::WriteAllText("$nested\$exe",'fixture')}
        $selected=$detect.Invoke($null,@("$work\library"))
        if($selected.Length -ne 1 -or $selected[0] -ne "$nested\saclet_cn.exe"){throw 'Nested Chinese launcher not preferred'}
        [IO.File]::WriteAllText("$nested\another_zh.exe",'fixture')
        if($detect.Invoke($null,@("$work\library")).Length -ne 2 -or
           $lib.GetMethod('Suggest',$static).Invoke($null,@("$work\library")) -ne ''){throw 'Ambiguous launcher silently selected'}
        [IO.File]::WriteAllText("$work\library\start.exe",'fixture')
        if($detect.Invoke($null,@("$work\library"))[0] -ne "$work\library\start.exe"){throw 'Root launcher not preferred'}
        if($lib.GetMethod('Cover',$static).Invoke($null,@($fixture)) -ne "$fixture\cover.png") {throw 'Cover priority'}
        foreach($bad in "$work\setup.exe","$fixture\cover.png","$fixture\missing.exe"){
            try { $lib.GetMethod('Validate',$static).Invoke($null,@($fixture,$bad)); throw 'Unsafe game path accepted' }
            catch [Reflection.TargetInvocationException] { }
            catch [Management.Automation.MethodInvocationException] { }
        }
        $getKey=$lib.GetMethod('Key',$static)
        $memoryKey=$app.GetType('DirectUnzip.SaveHints',$true).GetMethod('Key',$static).Invoke($null,@($fixture))
        $scan=$app.GetType('DirectUnzip.SaveSearch',$true).GetMethod('Scan',$static).Invoke($null,@($fixture,[string[]]@()))
        $hit=$scan.GetType().GetField('Results',$windowFlags).GetValue($scan)[0]
        $memory=$app.GetType('DirectUnzip.SaveHints',$true).GetMethod('Remember',$static).Invoke($null,@($hit))
        $profile=[Microsoft.Win32.Registry]::CurrentUser.CreateSubKey('Software\DirectUnzip')
        $keys=@{}
        foreach($name in 'Program','Detected','Played','AutoTarget','AutoScope','Alias','Versions','Favorite','Stage','Notes') { $keys[$name]=$getKey.Invoke($null,@($fixture,$name)) }
        $shelf=$app.GetType('DirectUnzip.GameShelf',$true).GetConstructors($windowFlags)[0].Invoke([object[]]::new(1))
        try {
            $previousLibrary=$profile.GetValue('Library')
            $importFlag=$profile.GetValue('ImportGames')
            $profile.SetValue('ImportGames','1')
            $auto=$lib.GetMethod('ImportExtracted',$static)
            $import=$auto.Invoke($null,@($fixture))
            Wait-ClientTask $import
            if($import.Result -ne 1){throw 'Extracted game missing from library'}
            $again=$auto.Invoke($null,@($fixture))
            Wait-ClientTask $again
            if($again.Result -ne 0){throw 'Import did not deduplicate'}
            $create=$app.GetType('DirectUnzip.NativeArchiveReader').GetMethod('Create',$static)
            foreach($ext in '7z','zip'){
                $file="$work\fixture.$ext"
                $create.Invoke($null,@($slot,$file,[Threading.CancellationToken]::None))
                if(!(Test-Path -LiteralPath $file)){throw "Missing $ext"}
                try {$create.Invoke($null,@($slot,$file,[Threading.CancellationToken]::None));throw 'Existing archive replaced'}
                catch [Management.Automation.MethodInvocationException] {}
            }
            $swatch=[Drawing.Bitmap]::new(18,18)
            $brush=[Drawing.Graphics]::FromImage($swatch)
            $brush.Clear([Drawing.Color]::Lime)
            $brush.Dispose()
            $color=$App.GetType('DirectUnzip.AppTheme').GetMethod('Sample',$static).Invoke($null,@($swatch))
            $swatch.Dispose()
            if($color.G -lt 130 -or $color.G -gt 135 -or $color.R -ne 0){throw 'Adaptive accent mismatch'}
            $form.Controls.Add($shelf)
            $shelf.BringToFront()
            $add=$shelf.GetType().GetMethod('AddFolder',$windowFlags)
            Wait-ClientTask ($add.Invoke($shelf,@($fixture,$false)))
            Wait-ClientTask ($add.Invoke($shelf,@($fixture,$false)))
            $folders=$shelf.GetType().GetField('paths',$windowFlags).GetValue($shelf)
            if(@($folders | Where-Object {$_ -eq $fixture}).Count -ne 1){throw 'Repeated addition duplicated library entry'}
            $details=$shelf.GetType().GetField('info',$windowFlags).GetValue($shelf)
            if($profile.GetValue($keys['Detected']) -ne $program -or !$details.Text.Contains('game_cn.exe')){throw 'Adding a folder did not bind and display its program'}
            if($profile.GetValue($keys['Program']) -or [IO.File]::ReadAllText("$slot\one.sav") -ne 'before'){throw 'Detected game launched or trusted without confirmation'}
            $aliasBox=$shelf.GetType().GetField('nickname',$windowFlags).GetValue($shelf)
            (Get-Controls $shelf | Where-Object Text -CEQ '自定义名称').PerformClick()
            Assert-ControlsFit $shelf @('保存名称','恢复默认','取消')
            $aliasBox.Text='cancelled'
            (Get-Controls $shelf | Where-Object Text -CEQ '取消').PerformClick()
            if($profile.GetValue($keys['Alias'])){throw 'Cancellation changed the display name'}
            (Get-Controls $shelf | Where-Object Text -CEQ '自定义名称').PerformClick()
            $aliasBox.Text='  爱丽丝 | 秋  '
            (Get-Controls $shelf | Where-Object Text -CEQ '保存名称').PerformClick()
            if($profile.GetValue($keys['Alias']) -ne '爱丽丝 | 秋' -or !$details.Text.Contains('爱丽丝 | 秋') -or
                $profile.GetValue($keys['Detected']) -ne $program -or ![IO.File]::Exists($program)) {throw 'Alias changed the folder or launcher'}
            $shelf.GetType().GetMethod('RefreshShelf',$windowFlags).Invoke($shelf,@($false))
            $shelf.GetType().GetMethod('SelectGame',$windowFlags).Invoke($shelf,@([int]($folders.Count-1)))
            $items=$shelf.GetType().GetField('shelf',$windowFlags).GetValue($shelf)
            if($items.SelectedItems[0].Text -ne '爱丽丝 | 秋'){throw 'Alias not restored'}
            (Get-Controls $shelf | Where-Object Text -CEQ '自定义名称').PerformClick()
            (Get-Controls $shelf | Where-Object Text -CEQ '恢复默认').PerformClick()
            if($items.SelectedItems[0].Text -ne 'fixture game'){throw 'Original folder title not restored'}
            $profile.SetValue($keys['Program'],"$fixture\missing.exe")
            if($lib.GetMethod('ProgramFor',$static).Invoke($null,@($fixture)) -ne $program){throw 'Stale launcher did not fall back to detected program'}
            $profile.SetValue($keys['Program'],"$fixture\game.exe")
            if($lib.GetMethod('ProgramFor',$static).Invoke($null,@($fixture)) -ne "$fixture\game.exe"){throw 'Manual override lost'}
            Wait-ClientTask ($shelf.GetType().GetMethod('Identify',$windowFlags).Invoke($shelf,@($fixture)))
            if($profile.GetValue($keys['Program']) -or $profile.GetValue($keys['Detected']) -ne $program){throw 'Explicit re-detection failed'}
            $profile.SetValue($keys['Program'],$program)
            $profile.SetValue($memoryKey,$memory)
            $profile.SetValue($keys['AutoScope'],'folder:'+$memory)
            $profile.SetValue($keys['AutoTarget'],$dest)
            $playing=$add.Invoke($shelf,@($fixture,$true))
            $deadline=[datetime]::UtcNow.AddSeconds(25)
            while(!$playing.IsCompleted -and [datetime]::UtcNow -lt $deadline) {
                [Windows.Forms.Application]::DoEvents()
                Start-Sleep -Milliseconds 20
            }
            if(!$playing.IsCompleted) {throw 'Game fixture did not exit'}
            if($playing.IsFaulted) {throw $playing.Exception}
            if([long]$profile.GetValue($keys['Played']) -lt 1) {throw 'Duration missing'}
            $copies=@(Get-ChildItem -LiteralPath $dest -Recurse -File)
            if($copies.Count -ne 1 -or [IO.File]::ReadAllText($copies[0].FullName) -ne 'after') {throw 'Exit backup scope or contents'}
            if(!$profile.GetValue($keys['Versions']).Contains($copies[0].DirectoryName)){throw 'Timeline missing exit backup'}
            [IO.File]::WriteAllText("$slot\one.sav",'later')
            $undo=$app.GetType('DirectUnzip.Versions').GetMethod('Rollback',$static).Invoke($null,@($copies[0].DirectoryName,$slot))
            if([IO.File]::ReadAllText("$slot\one.sav") -ne 'after' -or [IO.File]::ReadAllText("$undo\one.sav") -ne 'later'){throw 'Rollback lost a version'}
            $shelf.GetType().GetMethod('Overview',$windowFlags).Invoke($shelf,@())
            $index=$folders.IndexOf($fixture)
            $shelf.GetType().GetMethod('Profile',$windowFlags).Invoke($shelf,@($index))
            [Windows.Forms.Application]::DoEvents()
            Assert-ControlsFit $shelf @('保存修改','游玩笔记','存档时间线')
            $controls=Get-Controls $shelf | Where-Object Visible
            ($controls | Where-Object Text -CEQ '收藏' | Select-Object -First 1).Checked=$true
            ($controls | Where-Object {$_ -is [Windows.Forms.ComboBox]} | Select-Object -First 1).SelectedIndex=2
            ($controls | Where-Object {$_ -is [Windows.Forms.TextBox] -and $_.Multiline} | Select-Object -First 1).Text='chapter 2'
            ($controls | Where-Object Text -CEQ '保存修改' | Select-Object -First 1).PerformClick()
            if($profile.GetValue($keys['Stage']) -ne '已通关' -or $profile.GetValue($keys['Favorite']) -ne '1' -or $profile.GetValue($keys['Notes']) -ne 'chapter 2'){throw 'Game profile not persisted'}
            $profile.SetValue($keys['AutoScope'],'changed')
            try { $lib.GetMethod('Backup',$static).Invoke($null,@($fixture));throw 'Changed scope accepted' }
            catch [Management.Automation.MethodInvocationException] { }
            if(@(Get-ChildItem -LiteralPath $dest -Directory).Count -ne 1) {throw 'Unexpected second backup'}
        } finally {
            $shelf.Dispose()
            if($null -eq $importFlag){$profile.DeleteValue('ImportGames',$false)}else{$profile.SetValue('ImportGames',$importFlag)}
            if($null -eq $previousLibrary){$profile.DeleteValue('Library',$false)}else{$profile.SetValue('Library',$previousLibrary)}
            foreach($name in $keys.Values) {$profile.DeleteValue($name,$false)}
            $profile.DeleteValue($memoryKey,$false)
            $profile.Dispose()
        }
        'Game library verified discovery, cover priority, launch boundary, working directory, time and scoped backup.'
        $testPart=Join-Path $work (('a'*64)+'.du2')
        [IO.File]::WriteAllText($testPart,'test')
        [IO.File]::WriteAllText("$work/user.du2",'test')
        $policy.GetMethod('Clear',$static).Invoke($null,@())
        if ([IO.File]::Exists($testPart) -or ![IO.File]::Exists("$work/user.du2")) {throw 'Unexpected cache cleanup'}
        $oldEngine="$work/directunzip-7z-"+('1'*32)
        $newEngine="$work/directunzip-7z-"+('2'*32)
        foreach ($folder in @($oldEngine,$newEngine)) {
            $null=[IO.Directory]::CreateDirectory($folder)
            [IO.File]::WriteAllText("$folder/7z.exe",'fixture')
        }
        [IO.Directory]::SetLastWriteTimeUtc($oldEngine,[DateTime]::UtcNow.AddDays(-2))
        $game.GetMethod("ClearEngines",$static).Invoke($null,@($work))
        if ([IO.Directory]::Exists($oldEngine) -or ![IO.File]::Exists("$newEngine/7z.exe")) { throw 'Wrong engine cleanup' }
        $remember.SetValue($current,$false)
        $path="$work\test archive.zip"
        [IO.File]::Copy($Archive,$path)
        $direct=$formType.GetConstructor($WindowFlags,$null,[type[]]@([string]),$null).Invoke(@($path))
        try {
            $direct.StartPosition='Manual'
            $direct.Location=$Form.Location
            $formType.GetField('Direct',$WindowFlags).SetValue($direct,$true)
            $direct.Show()
            $deadline=[DateTime]::UtcNow.AddSeconds(15)
            do {
                [Windows.Forms.Application]::DoEvents()
                Start-Sleep -Milliseconds 15
                $result=$formType.GetField('result',$WindowFlags).GetValue($direct)
            } while (!$result -and [DateTime]::UtcNow -lt $deadline)
            if (!$result -or [IO.File]::ReadAllText("$result/使用说明.txt") -cne 'DirectUnzip UI test') {throw 'Shell direct extraction failed'}
        } finally { $direct.Dispose() }
    } finally {
        $remember.SetValue($current,$history)
        $cache.SetValue($null,$old)
        $folder=Get-Item -LiteralPath $work
        if ($folder.Parent.FullName -eq $root -and $folder.Name -match '^du-tools-[0-9a-f]{32}$' -and
                !($folder.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $folder.FullName -Force -Recurse
        }
    }
    'Workspace tests passed for temporary shell registration, direct extraction, diagnostics, progress and isolated cache cleanup.'
}

function Assert-BatchPackaging($Dialog, $DialogType) {
    $testRoot = Join-Path ([IO.Path]::GetTempPath()) ('directunzip-ui-pack-' + [Guid]::NewGuid().ToString('N'))
    [IO.Directory]::CreateDirectory($testRoot) > $null
    try {
        $cover = Join-Path $testRoot 'cover.mp4'
        $hex = '000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400'
        $bytes = for ($i = 0; $i -lt $hex.Length; $i += 2) { [Convert]::ToByte($hex.Substring($i, 2),16) }
        [IO.File]::WriteAllBytes($cover, [byte[]]$bytes)
        $inputs = $DialogType.GetField('inputs', $windowFlags).GetValue($Dialog)
        foreach ($name in @('first','second')) {
            $folder = Join-Path $testRoot $name
            [IO.Directory]::CreateDirectory($folder) > $null
            [IO.File]::WriteAllText((Join-Path $folder 'data.txt'), $name)
            $inputs.Add($folder)
        }
        $DialogType.GetField('coverPath', $windowFlags).GetValue($Dialog).Text = $cover
        $DialogType.GetField('separate', $windowFlags).GetValue($Dialog).Checked = $true
        $DialogType.GetField('password', $windowFlags).GetValue($Dialog).Text = 'FixtureCode'
        Wait-ClientTask ($DialogType.GetMethod('GenerateVideo', $windowFlags).Invoke($Dialog, @()))
        foreach ($name in @('first','second')) {
            if (!(Test-Path -LiteralPath (Join-Path $testRoot "$name.封装.mp4") -PathType Leaf)) {
                throw 'Batch packaging did not generate an MP4 for both folders.'
            }
        }
        if ($DialogType.GetField('status',$windowFlags).GetValue($Dialog).Text -notmatch '自动校验通过 2 个') {
            throw 'Automatic verification did not run for both completed videos'
        }
        $static=[Reflection.BindingFlags]'Static,NonPublic'
        $parts=$DialogType.Assembly.GetType('DirectUnzip.VideoParts',$true)
        $ct=[Threading.CancellationToken]::None
        $record=Join-Path $testRoot 'first.封装.mp4'
        $count=$parts.GetMethod('Split',$static).Invoke($null,@($record.ToString(),[long]125,$ct))
        $prefix=(Get-ChildItem -LiteralPath $testRoot -Filter '*.mp4.001')[0].FullName
        $joined=Join-Path $testRoot 'joined.mp4'
        $null=$parts.GetMethod('Join',$static).Invoke($null,@($prefix.ToString(),$joined.ToString(),$ct))
        if ($count -lt 2 -or (Get-FileHash $record).Hash -ne (Get-FileHash $joined).Hash) {throw 'Video split and join failed'}
        Wait-ClientTask ($DialogType.GetMethod('VerifyResult', $windowFlags).Invoke($Dialog, @()))
        if ($DialogType.GetField('status', $windowFlags).GetValue($Dialog).Text -notmatch '验证通过。共 2 个视频') {
            throw 'The batch results did not verify.'
        }
    } finally {
        $dir = Get-Item -LiteralPath $testRoot
        if ($dir.Parent.FullName -eq [IO.Path]::GetTempPath().TrimEnd('\') -and
            $dir.Name -match '^directunzip-ui-pack-[0-9a-f]{32}$' -and !($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $dir.FullName -Recurse -Force
        }
    }
}

$zip = [IO.Path]::GetTempFileName()
try {
    $package = [IO.Compression.ZipFile]::Open($zip, [IO.Compression.ZipArchiveMode]::Update)
    try {
        $writer = [IO.StreamWriter]::new($package.CreateEntry('使用说明.txt').Open())
        try { $writer.Write('DirectUnzip UI test') } finally { $writer.Dispose() }
    } finally { $package.Dispose() }

    & {
        $public = $true
        $relative = '公用版/解读.exe'
        $filename = (Resolve-Path -LiteralPath (Join-Path $ReleaseRoot $relative)).ProviderPath
        $app = [Reflection.Assembly]::LoadFrom($filename)
        $meterType = $app.GetType('DirectUnzip.TransferProgress', $true)
        $formType = $app.GetType('DirectUnzip.MainForm', $true)
        $form = $formType.GetConstructor($windowFlags, $null, [type[]]@([string]), $null).Invoke([object[]]::new(1))
        $mainControls = @('解读', '打开压缩包', '解压设置', '选择文件…', '选择目录…', '解压', '封装成视频…', '目录树与选择…', '自动解压内层包（视频沿用本次解压码）')
        if ($public) { $mainControls += @('游戏资源库','工具与外观','高级设置','整理与历史','任务队列','完整性检测','本地密码本') }
        try {
            $form.StartPosition = 'Manual'
            $form.Location = [Drawing.Point]::new(-16000, -16000)
            $form.Show()
            $sceneType=$app.GetType('DirectUnzip.SceneGallery',$true)
            $index=$sceneType.GetMethod('Index',[Reflection.BindingFlags]'Static,NonPublic')
            $day=[datetime]'2026-11-19'
            if($index.Invoke($null,@('',0,$day)) -ne -1 -or $index.Invoke($null,@('unknown',0,$day)) -ne -1){throw 'Backgrounds must default to local'}
            foreach($source in 'art','photo'){
                if($index.Invoke($null,@($source,2,$day)) -eq $index.Invoke($null,@($source,2,$day.AddDays(1)))){throw 'Scenes did not rotate'}
            }
            Assert-ControlsFit $form @('首页','游戏库','视频封装','任务中心','更换背景','图片与外观','更换图片','拖入文件，开始解压','批量解压','新建压缩包','最近使用')
            Save-Preview $form 'windows-start.png'
            Assert-PageArtwork $app
            Assert-WallpaperAndCrop $app $form
            Assert-ImageCorners $app $form
            Assert-SceneRefresh $app $form
            $nav=$formType.GetField('navigation',$windowFlags).GetValue($form)
            $nav[3].PerformClick()
            $movie=$formType.GetField('movie',$windowFlags).GetValue($form)
            if($movie.TopLevel -or $movie.Parent -eq $null){throw 'Video page must stay in the shell'}
            $hostPanel=$movie.Parent
            if ([Windows.Forms.SystemInformation]::IsMenuAnimationEnabled -and $hostPanel.Top -le 0) {
                throw 'Windows page entry did not animate'
            }
            Assert-ControlsFit $form @('选择视频…','生成视频','封装成视频')
            $movieType=$movie.GetType()
            $movieType.GetField('inputs',$windowFlags).GetValue($movie).Add('test-draft.zip')
            $movieType.GetField('coverPath',$windowFlags).GetValue($movie).Text='cover.mp4'
            $movieType.GetField('outputPath',$windowFlags).GetValue($movie).Text='test-output.mp4'
            $movieType.GetField('showPassword',$windowFlags).GetValue($movie).Checked=$true
            $movieType.GetField('split',$windowFlags).GetValue($movie).SelectedIndex=1
            $nav[0].PerformClick()
            if ($movie.Visible -or $movie.IsDisposed) {throw 'Navigation failed to retain the video draft'}
            $nav[1].PerformClick()
            $nav[3].PerformClick()
            Assert-ControlsFit $form @('选择视频…','生成视频','封装成视频')
            if(!$movie.Visible -or !$movieType.GetField('inputs',$windowFlags).GetValue($movie).Contains('test-draft.zip') -or
                $movieType.GetField('coverPath',$windowFlags).GetValue($movie).Text -ne 'cover.mp4' -or
                $movieType.GetField('outputPath',$windowFlags).GetValue($movie).Text -ne 'test-output.mp4' -or
                $movieType.GetField('split',$windowFlags).GetValue($movie).SelectedIndex -ne 1 -or
                $movieType.GetField('showPassword',$windowFlags).GetValue($movie).Checked) {throw 'Draft settings or password masking lost on navigation'}
            Save-Preview $form 'windows-movie.png'
            $movieType.GetField('close',$windowFlags).GetValue($movie).PerformClick()
            if(!$movie.IsDisposed -or $formType.GetField('movie',$windowFlags).GetValue($form)){throw 'Explicit close did not release draft'}
            $nav[3].PerformClick()
            $fresh=$formType.GetField('movie',$windowFlags).GetValue($form)
            if($movieType.GetField('inputs',$windowFlags).GetValue($fresh).Count -ne 0){throw 'Closed draft persisted'}
            $nav[1].PerformClick()
            if ($form.Text -cne '解读' -or (Get-Controls $form | Where-Object { $_.Text -match '公用版|离线' })) {
                throw 'The Windows header should contain only the app name and format description.'
            }
            $sample = @{ Detail = ''; Percent = 0 }
            $phaseLog = [Collections.Generic.List[string]]::new()
            $listener = [Action[int,string]]{ param($percent, $detail)
                $sample.Detail = $detail
                $sample.Percent = $percent
                if ($percent -eq 100) { $phaseLog.Add('done') } else { $phaseLog.Add($detail) }
            }
            $meter = $meterType.GetConstructors($windowFlags)[0].Invoke(@($listener))
            $bytesMethod = $meterType.GetMethod('Bytes', [Reflection.BindingFlags]'Static,NonPublic')
            $bytesMethod.Invoke($null, @($meter, [long]0, [long]4096))
            Start-Sleep -Milliseconds 300
            $bytesMethod.Invoke($null, @($meter, [long]2048, [long]4096))
            [Windows.Forms.Application]::DoEvents()
            if ($sample.Percent -ne 50 -or $sample.Detail -notmatch '/秒 · 约剩 .+ 秒') {
                throw "The transfer meter failed to report speed and remaining time: $($sample.Percent) $($sample.Detail)"
            }
            $writing = $meterType.GetMethod('Writing', [Reflection.BindingFlags]'Static,NonPublic')
            $writing.Invoke($null, @($meter, [long]0, [long]5GB))
            [Windows.Forms.Application]::DoEvents()
            if ($sample.Percent -ne 0 -or $sample.Detail -ne '最终写入 0%') { throw 'Write phase retained the old ETA.' }
            Start-Sleep -Milliseconds 300
            $writing.Invoke($null, @($meter, [long]3GB, [long]5GB))
            [Windows.Forms.Application]::DoEvents()
            if ($sample.Percent -ne 60 -or $sample.Detail -notmatch '^最终写入 60% .+/秒 · 约剩') {
                throw 'Incorrect 64-bit final write progress.'
            }
            $writing.Invoke($null, @($meter, [long]5GB, [long]5GB))
            [Windows.Forms.Application]::DoEvents()
            if ($sample.Percent -ge 100 -or $sample.Detail -notmatch '正在保存' -or $sample.Detail -match '约剩') {
                throw 'File reported complete before publication.'
            }
            $bytesMethod.Invoke($null, @($meter, [long]3072, [long]4096))
            [Windows.Forms.Application]::DoEvents()
            if ($sample.Percent -ne 75 -or $sample.Detail -ne '解压 75%') { throw 'Did not resume extraction after writing.' }
            Assert-ExtractionPhases $app $meter $phaseLog
            Assert-CodeFeedback $app $form
            Assert-ControlsFit $form ($mainControls + "拖入文件或点击这里选择`r`n`r`nZIP   ·   RAR   ·   7z   ·   MP4")
            $openCount=[Windows.Forms.Application]::OpenForms.Count
            $libraryButton=$formType.GetField('library',$windowFlags).GetValue($form)
            $libraryButton.PerformClick()
            $shelf=$formType.GetField('gamePage',$windowFlags).GetValue($form)
            Assert-ControlsFit $shelf @('游戏管理','全部游戏','更换图片')
            $overview=$shelf.GetType().GetField('overview',$windowFlags)
            $originalPage=$overview.GetValue($shelf)
            if(!$originalPage -or $shelf.GetType().GetField('shelfReady',$windowFlags).GetValue($shelf)){
                throw 'Library loaded hidden game details before they were requested'
            }
            $nav[0].PerformClick()
            $nav[2].PerformClick()
            Assert-ControlsFit $shelf @('游戏管理','全部游戏','更换图片')
            if(![object]::ReferenceEquals($originalPage,$overview.GetValue($shelf))){throw 'Unchanged library was rebuilt'}
            Save-Preview $form 'windows-library.png'
            (Get-Controls $shelf | Where-Object Text -CEQ '游戏管理' | Select-Object -First 1).PerformClick()
            $passwordField=$formType.GetField('password',$windowFlags).GetValue($form)
            $passwordField.Text='retained'
            $oldSize=$form.Size
            try {
                if($shelf.FindForm() -ne $form -or $libraryButton.Visible -or [Windows.Forms.Application]::OpenForms.Count -ne $openCount){throw 'Library must use the main window'}
                $art = [IO.Path]::GetFullPath((Join-Path $ReleaseRoot '../android/res/drawable-nodpi/jiedu.png'))
                if ([IO.File]::Exists($art)) {
                    $shelf.GetType().GetField('paths',$windowFlags).GetValue($shelf).Add([IO.Path]::GetDirectoryName($art))
                    $shelf.GetType().GetField('covers',$windowFlags).GetValue($shelf).Add($art)
                    $shelf.GetType().GetMethod('RefreshShelf',$windowFlags).Invoke($shelf,@($false))
                    $view=$shelf.GetType().GetField('shelf',$windowFlags).GetValue($shelf)
                    if ($view.Items[$view.Items.Count-1].Text -ne 'drawable-nodpi' -or $view.LargeImageList.Images.Count -ne $view.Items.Count) {
                        throw 'Game shelf artwork or title missing'
                    }
                    $item=$view.Items[$view.Items.Count-1]
                    if(!$item.Tag){throw 'Game play time missing'}
                    $item.EnsureVisible()
                    [Windows.Forms.Application]::DoEvents()
                    $picture=[Drawing.Bitmap]::new($view.Width,$view.Height)
                    try {
                        $view.DrawToBitmap($picture,$view.ClientRectangle)
                        $bounds=$item.Bounds
                        $sample=$picture.GetPixel(19,[int]($bounds.Top+$bounds.Height/2))
                        if($sample.ToArgb() -eq $view.BackColor.ToArgb()){throw 'Game row or cover not painted'}
                    } finally {$picture.Dispose()}
                }
                $form.Size=$form.MinimumSize
                Assert-ControlsFit $shelf @('返回解压','自定义名称','启动游戏','添加后立即启动','重新识别','设置启动程序','退出备份','批量添加','添加游戏','选择封面','备份存档','恢复到新目录','运行环境','闪退诊断','保存文件清单','核对文件','自动识别存档')
                Save-Preview $shelf 'windows-games.png'
                $button=Get-Controls $shelf | Where-Object Text -CEQ '启动游戏' | Select-Object -First 1
                $type=$button.GetType()
                if($type.Name -ne 'ActionButton'){throw 'Game launch button lacks press feedback'}
                $press=$type.GetField('press',$windowFlags)
                $bitmap=[Drawing.Bitmap]::new($button.Width,$button.Height)
                try {
                    $button.DrawToBitmap($bitmap,$button.ClientRectangle)
                    $originalPixel=$bitmap.GetPixel(12,12)
                    $mouse=[Windows.Forms.MouseEventArgs]::new([Windows.Forms.MouseButtons]::Left,1,12,12,0)
                    $type.GetMethod('OnMouseDown',$windowFlags).Invoke($button,@($mouse))
                    if($press.GetValue($button) -le 0){throw 'Pointer feedback missing'}
                    $type.GetMethod('OnMouseLeave',$windowFlags).Invoke($button,@([EventArgs]::Empty))
                    $button.Enabled=$false
                    $button.Enabled=$true
                    if($press.GetValue($button) -ne 0){throw 'Disabled button stayed pressed'}
                    $argsDown=[Windows.Forms.KeyEventArgs]::new([Windows.Forms.Keys]::Space)
                    $type.GetMethod('OnKeyDown',$windowFlags).Invoke($button,@($argsDown))
                    $button.DrawToBitmap($bitmap,$button.ClientRectangle)
                    if($press.GetValue($button) -le 0 -or $originalPixel -eq $bitmap.GetPixel(12,12)){throw 'Button press is invisible'}
                    $type.GetMethod('OnLostFocus',$windowFlags).Invoke($button,@([EventArgs]::Empty))
                    for($tick=0;$tick -lt 30 -and $press.GetValue($button) -gt 0;$tick++){
                        Start-Sleep -Milliseconds 24
                        [Windows.Forms.Application]::DoEvents()
                    }
                    if($press.GetValue($button) -ne 0){throw 'Button did not return to idle'}
                }finally{$bitmap.Dispose()}
                $searchType=$app.GetType('DirectUnzip.SaveSearch',$true)
                $method=$shelf.GetType().GetMethod('SaveChoices',[Reflection.BindingFlags]'Static,NonPublic')
                $choices=$method.Invoke($null,@([Activator]::CreateInstance($searchType,$true)))
                try {
                    $choices.Show($shelf)
                    $choices.Size=$choices.MinimumSize
                    Assert-ControlsFit $choices @('开始对比','记住位置','清除记忆','选择备份位置…','手动选择存档…','取消')
                    if ((Get-Controls $choices | Where-Object Text -EQ '选择备份位置…').Enabled) {throw 'Empty result allows backup'}
                } finally { $choices.Dispose() }
                $sampleSearch=[Activator]::CreateInstance($searchType,$true)
                $matches=$searchType.GetField('Results',$windowFlags).GetValue($sampleSearch)
                $hitType=$app.GetType('DirectUnzip.SaveSearch+Match',$true)
                foreach ($folder in 'D:\花月\www\save','D:\花月\game\saves') {
                    $item=[Activator]::CreateInstance($hitType,$true)
                    $hitType.GetField('Folder',$windowFlags).SetValue($item,$folder)
                    $hitType.GetField('Evidence',$windowFlags).SetValue($item,'存档特征 1 个 · 整个目录')
                    $matches.Add($item)
                }
                $choices=$method.Invoke($null,@($sampleSearch))
                try {
                    $choices.Show($shelf)
                    $list=Get-Controls $choices | Where-Object {$_ -is [Windows.Forms.ListBox]} | Select-Object -First 1
                    if ($choices.Tag -ne $matches[0] -or $list.Items.Count -ne 2) {throw 'First detection missing'}
                    $list.SelectedIndex=1
                    if ($choices.Tag -ne $matches[1] -or !(Get-Controls $choices | Where-Object Text -EQ '选择备份位置…').Enabled) {
                        throw 'Selected backup source did not change'
                    }
                } finally { $choices.Dispose() }
                (Get-Controls $shelf | Where-Object Text -CEQ '返回解压').PerformClick()
                if($shelf.Visible -or !$libraryButton.Visible -or $passwordField.Text -ne 'retained'){throw 'Return to extraction failed'}
                $passwordField.Clear()
                $libraryButton.PerformClick()
                (Get-Controls $shelf | Where-Object Text -CEQ '游戏管理' | Select-Object -First 1).PerformClick()
                if(!$shelf.Visible -or $shelf.FindForm() -ne $form){throw 'Library not reused'}
            } finally {
                $form.Size=$oldSize
                if($shelf.Visible){(Get-Controls $shelf | Where-Object Text -CEQ '返回解压').PerformClick()}
            }
            $organize = $app.GetType('DirectUnzip.OrganizeDialog',$true).GetConstructors($windowFlags)[0].Invoke(@('D:\测试\game.zip'))
            try {
                $organize.Show($form)
                Assert-ControlsFit $organize @('智能英文路径','智能目录整理','解压历史','清空历史','保存')
                $organize.Size = $organize.MinimumSize
                Assert-ControlsFit $organize @('智能英文路径','智能目录整理','解压历史','清空历史','保存')
            } finally { $organize.Dispose() }
            $normalSize = $form.Size
            $form.Size = $form.MinimumSize
            Assert-ControlsFit $form $mainControls
            $form.Size = $normalSize
            $palette = $app.GetType('DirectUnzip.AppTheme', $true)
            $static = [Reflection.BindingFlags]'Static,NonPublic'
            $mode = $palette.GetMethod('ApplyMode', $static)
            $initial = $palette.GetField('Dark', $static).GetValue($null)
            $original = $form.BackColor
            $mode.Invoke($null, @($form, !$initial))
            if ($public) { Assert-SettingsTheme $form $palette }
            if ($form.BackColor -eq $original) { throw 'The theme switch did not change the window background.' }
            if ($public) { Save-Preview $form 'windows-alternate.png' }
            $mode.Invoke($null, @($form, $initial))
            if ($public) { Assert-SettingsTheme $form $palette }
            if ($form.BackColor -ne $original) { throw 'The original theme could not be restored.' }
            if ($public) {
                Save-Preview $form 'windows-public.png'
                $limits = [Activator]::CreateInstance($app.GetType('DirectUnzip.TransferSettingsDialog', $true), $true)
                try {
                    $limits.StartPosition = 'Manual'
                    $limits.Location = $form.Location
                    $limits.Show($form)
                    $ink = $palette.GetProperty('Ink',$static).GetValue($null,$null)
                    $field = $palette.GetProperty('Field',$static).GetValue($null,$null)
                    if ($limits.ForeColor -ne $ink) { throw 'Settings labels must use the theme text colour.' }
                    foreach ($inputField in $limits.Controls) {
                        if (($inputField -is [Windows.Forms.NumericUpDown] -or $inputField -is [Windows.Forms.ComboBox]) -and
                            ($inputField.BackColor -ne $field -or $inputField.ForeColor -ne $ink)) {
                            throw 'Settings inputs must follow the current theme.'
                        }
                    }
                    Assert-ControlsFit $limits @('内层累计解压上限（GiB）','普通内层包深度（1–64）','同密码视频深度（1–64）',
                        '解除内层容量限制，仍检查磁盘空间','解压模式','视频封装断点续传（8 MiB 起，关闭更快）','清除断点','保存','关于与开源许可')
                    $mode = $limits.Controls | Where-Object { $_ -is [Windows.Forms.ComboBox] }
                    if (($mode.Items -join ',') -ne '极速模式,稳定模式,智能模式') { throw 'Extraction choices missing.' }
                    foreach ($index in 0..2) {
                        $mode.SelectedIndex = $index
                        $hint = @('直接写入','加密断点','4 GiB')[$index]
                        if (!($limits.Controls | Where-Object { $_.Text -like "*$hint*" })) { throw "Missing hint: $hint" }
                    }
                    $toggle = $limits.Controls | Where-Object Text -CEQ '解除内层容量限制，仍检查磁盘空间'
                    $size = $limits.Controls | Where-Object { $_ -is [Windows.Forms.NumericUpDown] -and $_.Maximum -gt 64 }
                    $toggle.Checked = $true
                    if ($size.Enabled) { throw 'Capacity input did not turn off.' }
                    $toggle.Checked = $false
                    if (!$size.Enabled) { throw 'Capacity input did not turn on.' }
                } finally { $limits.Dispose() }
            }

            $load = $formType.GetMethod('LoadFile', $windowFlags).Invoke($form, @($zip))
            $deadline = [DateTime]::UtcNow.AddSeconds(10)
            while (!$load.IsCompleted -and [DateTime]::UtcNow -lt $deadline) {
                [Windows.Forms.Application]::DoEvents()
                Start-Sleep -Milliseconds 20
            }
            if (!$load.IsCompleted) { throw 'Could not finish loading the test archive.' }
            $load.GetAwaiter().GetResult() > $null
            $all = @(Get-Controls $form | Where-Object Visible)
            $list = $all | Where-Object { $_ -is [Windows.Forms.ListView] }
            $extract = $all | Where-Object Text -CEQ '解压'
            if (!$list.Visible -or $list.Items.Count -ne 1 -or
                $list.Items[0].Text -cne '使用说明.txt' -or !$extract.Enabled) {
                throw 'The file preview or extraction action did not update.'
            }
            $theme = $all | Where-Object { $_.Text -in @('深色模式','浅色模式') }
            if (!$theme) { throw 'Theme switch is missing.' }
            $members = $app.GetType('DirectUnzip.MemberPicker', $true)
            $archive = $formType.GetField('archive', $windowFlags).GetValue($form)
            $picker = $members.GetConstructors($windowFlags)[0].Invoke(@($archive,$null))
            try {
                $picker.StartPosition = 'Manual'
                $picker.Location = $form.Location
                $picker.Show($form)
                Assert-ControlsFit $picker @('全选','清空','预览','确认选择')
                $tree = Get-Controls $picker | Where-Object { $_ -is [Windows.Forms.TreeView] }
                if (!$tree.Nodes[0].Checked) { throw 'Tree did not initially select all files.' }
                (Get-Controls $picker | Where-Object Text -CEQ '清空').PerformClick()
                if ($tree.Nodes[0].Checked) { throw 'Clear did not update the tree.' }
            } finally { $picker.Dispose() }

            $dialogType = $app.GetType('DirectUnzip.VideoPackageDialog', $true)
            $dialog = $dialogType.GetConstructor($windowFlags, $null, [type[]]@([string], [string]), $null).Invoke([object[]]::new(2))
            try {
                $dialog.StartPosition = 'Manual'
                $dialog.Location = $form.Location
                $dialog.Show($form)
                $dialogControls = @('封装成视频', '选择文件…', '选择文件夹…', '选择视频…', '另存为…', '生成视频', '验证封装', '分别生成视频', '清空来源')
                Assert-ControlsFit $dialog $dialogControls
                if ($public) { Save-Preview $dialog 'windows-video.png' }
                Assert-BatchPackaging $dialog $dialogType
                $dialogType.GetField('separate', $windowFlags).GetValue($dialog).Checked = $false
                Assert-ControlsFit $dialog @('自动校验','断点续传','估算大小与时间')
                $dialog.Size = $dialog.MinimumSize
                Assert-ControlsFit $dialog @('自动校验','断点续传','估算大小与时间')
                Assert-ControlsFit $dialog $dialogControls
            } finally { $dialog.Dispose() }
            $nav=$formType.GetField('navigation',$windowFlags).GetValue($form)
            $nav[4].PerformClick()
            $batch=$formType.GetField('batch',$windowFlags).GetValue($form)
            $batchType=$batch.GetType()
            if($batch -is [Windows.Forms.Form] -or $batch.Parent -ne $formType.GetField('pages',$windowFlags).GetValue($form)){throw 'Detached queue window'}
            $oldSize=$form.Size
            try {
                $form.Size=$form.MinimumSize
                Assert-ControlsFit $form @('选择目录…','开始解压','解压所选','清空列表','多层解压','添加文件','上移','下移','移除','暂停')
                Save-Preview $form 'windows-tasks.png'
                $batchType.GetMethod('Append',$windowFlags).Invoke($batch,(,[string[]]@($zip,$zip,'queue-second.zip')))
                $nav[5].PerformClick()
                $settings=$formType.GetField('settingsPage',$windowFlags).GetValue($form)
                if($batch.Visible -or !$settings.Visible -or $settings.Parent -ne $batch.Parent){throw 'Settings are not in the shell'}
                Assert-ControlsFit $form @('主题颜色','背景效果','解压后自动入库','内置手绘','每日手绘','每日实景','选择背景图片…','调整当前背景','清理临时文件和断点','添加当前用户右键解压','合并 MP4 分卷','扫描解压结果')
                Save-Preview $form 'windows-settings.png'
                $nav[4].PerformClick()
                Assert-ControlsFit $form @('上移','清空列表')
                if($settings.Visible -or !$batch.Visible){throw 'Queue disappeared'}
                $rows = $batchType.GetField('list',$windowFlags).GetValue($batch)
                if ($rows.Items.Count -ne 2) {throw 'Queue did not deduplicate pending jobs'}
                $rows.Items[1].Selected = $true
                (Get-Controls $batch | Where-Object Text -CEQ '上移').PerformClick()
                if ($rows.Items[0].Text -cne 'queue-second.zip') {throw 'Pending task failed to move'}
                (Get-Controls $batch | Where-Object Text -CEQ '移除').PerformClick()
                if ($rows.Items.Count -ne 1) {throw 'Pending task failed to leave queue'}
                (Get-Controls $batch | Where-Object Text -CEQ '清空列表').PerformClick()
                if($rows.Items.Count){throw 'Queue not cleared'}
            } finally { $form.Size=$oldSize; $nav[1].PerformClick() }
            Assert-WorkspaceTools $app $form $zip $windowFlags
        } finally { $form.Dispose() }
    }
} finally { Remove-Item -LiteralPath $zip -Force }
'Windows release layouts verified at normal and minimum sizes, including the archive preview and video dialog.'
