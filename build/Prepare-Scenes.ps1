# Artist permits embedding as application backgrounds. Keep raw files out of the source distribution.
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$cache=Join-Path $root '.cache/illustrations'
[IO.Directory]::CreateDirectory($cache) > $null
$entries=Get-Content -LiteralPath "$root/scenes.txt"
foreach ($index in 0..6) {
    $url,$sha=$entries[$index].Split(' ')
    if (!$url.StartsWith('https://gakaisozai.up.seesaa.net/') -or $sha -notmatch '^[0-9A-F]{64}$') {throw 'Invalid background entry'}
    $target=Join-Path $cache "$index.jpg"
    if ((Test-Path -LiteralPath $target) -and (Get-FileHash $target).Hash -eq $sha) {continue}
    $tmp=Join-Path $cache "$index.tmp"
    Invoke-WebRequest $url -OutFile $tmp -MaximumRedirection 0 -TimeoutSec 40 -MaximumRetryCount 2
    if ((Get-FileHash $tmp).Hash -ne $sha) {throw "Background $index did not match the reviewed illustration"}
    Move-Item -Force -LiteralPath $tmp -Destination $target
}
