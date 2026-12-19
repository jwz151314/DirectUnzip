param([Parameter(Mandatory)][string]$WindowsExe,[Parameter(Mandatory)][string]$JdkDir)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetTempPath().TrimEnd('\')
$work = [IO.Directory]::CreateDirectory((Join-Path $root ('du-tasks-' + [guid]::NewGuid().ToString('N')))).FullName
$app = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $WindowsExe).ProviderPath)
$static = [Reflection.BindingFlags]'Static,NonPublic'
$instance = [Reflection.BindingFlags]'Instance,NonPublic'
$reader = $app.GetType('DirectUnzip.ArchiveReader',$true)
$token = [Threading.CancellationToken]::None
$progress = [Progress[int]]::new()
Add-Type -TypeDefinition @'
using System;
using System.Reflection;
using System.Threading;
using System.Threading.Tasks;
public static class BackgroundFixture {
    public static Action<int,string> Listener() { return (n,s) => {}; }
    public static Task<string> Run(MethodInfo method, object[] args) {
        return Task.Run(() => {
            try { return (string)method.Invoke(null,args); }
            catch (TargetInvocationException e) when (e.InnerException is OperationCanceledException) { return "cancelled"; }
        });
    }
}
'@
try {
    $path = "$work/game.png"
    $zip = [IO.Compression.ZipFile]::Open($path,'Create')
    try {
        foreach ($name in 'ok.bin','data.bin') {
            $stream = $zip.CreateEntry($name,'NoCompression').Open()
            try { $stream.Write([byte[]]::new(3MB)) } finally { $stream.Dispose() }
        }
    } finally { $zip.Dispose() }
    [IO.File]::Copy($path,"$work/copy.zip")
    $bytes = [IO.File]::ReadAllBytes($path)
    $bytes[4MB] = 23
    $bad = "$work/broken.zip"
    [IO.File]::WriteAllBytes($bad,$bytes)
    $pkg = $reader.GetMethod('Inspect',$static).Invoke($null,@($path,$token))
    $hint = $reader.GetMethod('FormatHint',$static)
    if ($hint.Invoke($null,@($path,$pkg)) -notmatch 'ZIP' -or $hint.Invoke($null,@("real.ZIP",$pkg))) {throw 'Type mismatch'}
    $verify = $reader.GetMethod('VerifyAll',$static)
    if ($verify.Invoke($null,@($path,'',$progress,$token)) -ne 2) {throw 'Whole archive was not checked'}
    try {
        $null = $verify.Invoke($null,@($bad,'',$progress,$token))
        throw 'Bad CRC accepted'
    } catch [System.Management.Automation.MethodInvocationException] {
        if ($_.Exception.GetBaseException() -isnot [IO.InvalidDataException]) { throw }
    }
    if (Get-ChildItem -LiteralPath $work -Directory -Force) {throw 'Verification wrote output'}
    $vault = $app.GetType('DirectUnzip.LocalVault',$true)
    $identity = $vault.GetMethod('Identity',$static)
    $id = $identity.Invoke($null,@($path,$token))
    $changed = $identity.Invoke($null,@($bad,$token))
    if ($id -eq $changed -or $id -ne $identity.Invoke($null,@("$work/copy.zip",$token))) {throw 'Fingerprint mismatch'}
    $book = $vault.GetConstructors($instance)[0].Invoke(@("$work/vault"))
    $secret = 'fixture-only-密码'
    $save = $vault.GetMethod('Save',$instance)
    $read = $vault.GetMethod('Read',$instance)
    $save.Invoke($book,@($id,$secret))
    if ($read.Invoke($book,@($id)) -cne $secret -or $read.Invoke($book,@($changed))) {throw 'Incorrect vault match'}
    if ([IO.File]::ReadAllText("$work/vault/$id.vault").Contains($secret)) {throw 'Plaintext password persisted'}
    $save.Invoke($book,@($id,'new-fixture'))
    if ($read.Invoke($book,@($id)) -cne 'new-fixture') {throw 'Vault update failed'}
    $vault.GetMethod('Forget',$instance).Invoke($book,@($id))
    if ($read.Invoke($book,@($id))) {throw 'Forget failed'}
    $save.Invoke($book,@($id,$secret))
    $vault.GetMethod('Clear',$instance).Invoke($book,$null)
    if ($read.Invoke($book,@($id))) {throw 'Clear failed'}
    foreach ($cancel in $true,$false) {
        $cts = [Threading.CancellationTokenSource]::new()
        $gateType = $app.GetType('DirectUnzip.PauseGate',$true)
        $gate = [Activator]::CreateInstance($gateType,$true)
        $set = $gateType.GetMethod('Set',$instance)
        $set.Invoke($gate,@($true))
        $meterType = $app.GetType('DirectUnzip.TransferProgress',$true)
        $meter = $meterType.GetConstructors($instance)[0].Invoke(@([BackgroundFixture]::Listener()))
        $meterType.GetField('Gate',$instance).SetValue($meter,$gate)
        $out = [IO.Directory]::CreateDirectory("$work/out-$cancel").FullName
        $task = [BackgroundFixture]::Run($reader.GetMethod('Extract',$static),@($path,$out.PSObject.BaseObject,'',$meter,$cts.Token))
        try {
            Start-Sleep -Milliseconds 220
            if ($task.IsCompleted) {throw 'Extraction bypassed pause'}
            if ($cancel) { $cts.Cancel() } else { $set.Invoke($gate,@($false)) }
            if (!$cancel -and $gateType.GetField('Revision',$instance).GetValue($gate) -ne 1) {throw 'Speed meter was not reset'}
            if (!$task.Wait(15000)) {throw 'Paused task did not wake'}
            if ($cancel) {
                if ($task.Result -ne 'cancelled' -or (Get-ChildItem -LiteralPath $out -Force)) {throw 'Cancelled extraction left output'}
            } elseif ((Get-Item -LiteralPath "$($task.Result)/data.bin").Length -ne 3MB) {throw 'Incomplete resume'}
        } finally { $cts.Cancel(); $set.Invoke($gate,@($false)); $cts.Dispose() }
    }
    'Windows pause, cancellation, signature detection, verification and user-bound vault passed.'
    $java = "$PSScriptRoot/../android/src/cn/directunzip/mobile"
    & "$JdkDir/bin/javac.exe" -encoding UTF-8 -d $work "$java/ArchiveEngine.java" "$java/TaskControl.java" "$java/TaskQueue.java" "$java/LocalVault.java" "$PSScriptRoot/TaskSmoke.java"
    if ($LASTEXITCODE) {throw 'Task tests failed to compile'}
    & "$JdkDir/bin/java.exe" -cp $work cn.directunzip.mobile.TaskSmoke $work
    if ($LASTEXITCODE) {throw 'Android task tests failed'}
} finally {
    $folder = Get-Item -LiteralPath $work
    if ($folder.Parent.FullName -eq $root -and $folder.Name -match '^du-tasks-[0-9a-f]{32}$' -and
        !($folder.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $folder.FullName -Recurse -Force
    }
}
