# adb + uiautomator helpers shared by the emulator checks. Dot-source this file.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$pkg = 'app.afterlight.rescue'
$qa = Join-Path $env:TEMP 'afterlight-qa'
New-Item -ItemType Directory -Force -Path $qa | Out-Null
# Same list AppFlowTest grants. SMS and phone calls are deliberately left out.
$radioPermissions = 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION', 'BLUETOOTH_SCAN', 'BLUETOOTH_ADVERTISE', 'BLUETOOTH_CONNECT', 'NEARBY_WIFI_DEVICES', 'POST_NOTIFICATIONS'

function Grant-RadioPermissions { foreach ($p in $radioPermissions) { & $adb shell pm grant $pkg "android.permission.$p" 2>&1 | Out-Null } }

function Short([string]$s, [int]$n = 200) { if ($s.Length -le $n) { $s } else { $s.Substring(0, $n) } }

# Current screen as XML. Returns an empty hierarchy when the dump fails (for example mid-animation).
function Get-Screen {
    & $adb shell rm -f /sdcard/afl-ui.xml 2>&1 | Out-Null
    & $adb shell uiautomator dump /sdcard/afl-ui.xml 2>&1 | Out-Null
    $raw = (& $adb exec-out cat /sdcard/afl-ui.xml 2>$null) -join "`n"
    if ($raw -notmatch '<hierarchy') { return [xml]'<hierarchy/>' }
    [xml]$raw
}

function Find-Node([xml]$screen, [string]$text, [bool]$contains) {
    foreach ($n in $screen.SelectNodes('//node')) {
        $t = $n.GetAttribute('text'); $d = $n.GetAttribute('content-desc')
        if ($contains) { if ($t -like "*$text*" -or $d -like "*$text*") { return $n } }
        elseif ($t -eq $text -or $d -eq $text) { return $n }
    }
    $null
}

function Invoke-Tap($node) {
    if ($node.GetAttribute('bounds') -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2); $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
        & $adb shell input tap $x $y
    }
}

function Wait-Text {
    param([string]$Text, [int]$TimeoutSec = 20, [switch]$Contains, [switch]$Scroll)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        $node = Find-Node (Get-Screen) $Text $Contains.IsPresent
        if ($node) { return $node }
        if ($Scroll) { & $adb shell input swipe 540 1500 540 900 250 }
        Start-Sleep -Milliseconds 500
    }
    throw "text not found within ${TimeoutSec}s: '$Text'"
}

function Move-ToTop { 1..8 | ForEach-Object { & $adb shell input swipe 540 600 540 1700 150 } }

# Compose only exposes on-screen nodes to uiautomator, so search the whole scrollable screen.
# Substring match by default; -Exact for short labels such as 'SOS' that also appear inside sentences.
function Find-Anywhere([string]$Text, [int]$MaxSwipes = 10, [switch]$Exact) {
    Move-ToTop
    for ($i = 0; $i -le $MaxSwipes; $i++) {
        $node = Find-Node (Get-Screen) $Text (-not $Exact.IsPresent)
        if ($node) { return $node }
        & $adb shell input swipe 540 1500 540 800 300
        Start-Sleep -Milliseconds 300
    }
    $null
}

function Wait-Anywhere([string]$Text, [int]$TimeoutSec = 30, [switch]$Exact) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    do { $node = Find-Anywhere $Text -Exact:$Exact; if ($node) { return $node } } while ((Get-Date) -lt $deadline)
    throw "text not found anywhere within ${TimeoutSec}s: '$Text'"
}

function Remove-DeviceTempFiles { & $adb shell rm -f /sdcard/afl-ui.xml /sdcard/afl-shot.png /data/local/tmp/afl-settings.xml 2>&1 | Out-Null }

function Save-Screenshot([string]$name) {
    & $adb shell screencap -p /sdcard/afl-shot.png
    & $adb pull /sdcard/afl-shot.png "$qa\$name" 2>&1 | Out-Null
    "screenshot: $qa\$name"
}

function Get-CrashLines { @(& $adb logcat -b crash -d 2>$null | Where-Object { $_ -match 'FATAL|AndroidRuntime' }) }
