# End-to-end demo flow with the DEBUG app on the emulator and the Docker stack:
#   citizen + sync server http://10.0.2.2:8180 (the host loopback) + one emergency contact
#   -> "Register my contacts with the server" -> SOS -> upload -> Kafka -> notification -> dashboard.
# Only adb and HTTP are used; repository files are not modified. The contact number is fictional and
# nothing can be texted: SEND_SMS is not granted and the server only logs notifications.
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
. "$PSScriptRoot\ui-lib.ps1"
$repo = (Resolve-Path "$PSScriptRoot\..\..").Path
$envMap = @{}; Get-Content "$repo\docker\.env" | ForEach-Object { if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') { $envMap[$Matches[1]] = $Matches[2] } }
$auth = @{ Authorization = "Bearer $($envMap.DASHBOARD_TOKEN)" }
function Get-Summary { Invoke-RestMethod http://127.0.0.1:8181/api/v1/dashboard/summary -Headers $auth -TimeoutSec 30 }
function Get-Rows {
    $r = Invoke-RestMethod 'http://127.0.0.1:8181/api/v1/dashboard/sos?limit=200' -Headers $auth -TimeoutSec 30
    if ($null -eq $r) { return @() }
    if ($r -is [array]) { return $r }
    foreach ($p in 'items', 'sos', 'data', 'rows') { if ($r.PSObject.Properties.Name -contains $p) { return @($r.$p) } }
    @($r)
}
$t0 = Get-Date

# 1. Debug app installed with fresh data, then the same radio and notification permissions AppFlowTest grants.
'install debug app: ' + ((& $adb install -r "$repo\app\build\outputs\apk\debug\app-debug.apk" 2>&1) | Select-Object -Last 1)
& $adb shell am force-stop $pkg
& $adb shell pm clear $pkg | Out-Null
Grant-RadioPermissions
& $adb logcat -b crash -c
"emulator network validated: " + [bool](& $adb shell dumpsys connectivity | Select-String -SimpleMatch 'VALIDATED' -Quiet)

# 2. What a user would type in Setup, written before the first launch.
# +1 555-0100..0199 is reserved for fictional use, so this number can never reach a real person.
$family = '[{&quot;name&quot;:&quot;Demo Contact&quot;,&quot;phone&quot;:&quot;+15555550123&quot;}]'
$prefs = @"
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="role">CITIZEN</string>
    <string name="display_name">QA Demo</string>
    <string name="server_url">http://10.0.2.2:8180</string>
    <string name="family">$family</string>
</map>
"@
[IO.File]::WriteAllText("$qa\afl-settings.xml", $prefs, (New-Object Text.UTF8Encoding($false)))
& $adb push "$qa\afl-settings.xml" /data/local/tmp/afl-settings.xml 2>&1 | Out-Null
& $adb shell chmod 644 /data/local/tmp/afl-settings.xml
& $adb shell run-as $pkg mkdir -p shared_prefs
& $adb shell run-as $pkg cp /data/local/tmp/afl-settings.xml shared_prefs/settings.xml
"prefs on the phone: " + (((& $adb shell run-as $pkg cat shared_prefs/settings.xml) -join ' ') -replace '\s+', ' ')

# 3. Launch and open Real mode.
& $adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>&1 | Out-Null
Invoke-Tap (Wait-Text 'Real' 30)
Start-Sleep 1
$role = Find-Node (Get-Screen) 'I may need help (person)' $false
if ($role) { 'role picker shown: choosing the citizen role in the UI'; Invoke-Tap $role }

# 4. Register the emergency contact with the server.
$s0 = Get-Summary
Invoke-Tap (Wait-Text 'Register my contacts with the server' 60 -Scroll)
$answer = Wait-Text 'Server answer:' 30 -Contains
"registration -> $($answer.GetAttribute('text'))"
Save-Screenshot 'e2e-1-registered.png'

# 5. Press SOS and follow the screen.
Move-ToTop
$before = @(Get-Rows | ForEach-Object { $_.id })
Invoke-Tap (Wait-Text 'SOS' 30 -Scroll)
$sw = [Diagnostics.Stopwatch]::StartNew()
$null = Wait-Text 'Sending SOS in' 5 -Contains
'countdown shown'
$saved = Wait-Anywhere 'Saved on this phone: At' 30
"phone shows: $($saved.GetAttribute('text'))  ($($sw.ElapsedMilliseconds) ms after pressing SOS, includes the 5 s countdown)"
try { $up = Wait-Anywhere 'Reached the server at' 60; "phone shows: $($up.GetAttribute('text'))  ($($sw.ElapsedMilliseconds) ms)" ; Save-Screenshot 'e2e-2-sos-uploaded.png' }
catch { "FAIL: the phone never showed 'Reached the server at'" }
$ev = Find-Anywhere 'server answered for'
if ($ev) { "app event log: $($ev.GetAttribute('text'))" }

# 6. Server side: dashboard row, notification, counters.
$row = $null
for ($i = 0; $i -lt 30 -and -not $row; $i++) { $row = Get-Rows | Where-Object { $_.id -notin $before } | Select-Object -First 1; if (-not $row) { Start-Sleep 1 } }
if ($row) { 'dashboard row: ' + ($row | ConvertTo-Json -Compress) } else { 'FAIL: no new SOS row on the dashboard' }
Start-Sleep 3
$s1 = Get-Summary
"summary before: registeredUsers=$($s0.registeredUsers) activeSos=$($s0.activeSos) notificationsSent=$($s0.notificationsSent) notificationsFailed=$($s0.notificationsFailed)"
"summary after:  registeredUsers=$($s1.registeredUsers) activeSos=$($s1.activeSos) notificationsSent=$($s1.notificationsSent) notificationsFailed=$($s1.notificationsFailed)"
$since = [int]((Get-Date) - $t0).TotalSeconds + 10
$logs = docker compose -f "$repo\docker\compose.yaml" logs backend --since "${since}s" 2>&1
$logs | Select-String -Pattern 'user registered|notification' | Select-Object -Last 4 | ForEach-Object { Short ($_.Line -replace '^.*?(INFO|WARN|ERROR)', '$1') 190 }
if ($row) { 'backend notification logged for this SOS: ' + [bool]($logs | Select-String -SimpleMatch "sos=$($row.id)" -Quiet) }
$crash = Get-CrashLines
"app crash lines: $($crash.Count)"; $crash | Select-Object -First 5 | ForEach-Object { Short $_ 190 }
'app process alive: ' + [bool](& $adb shell pidof $pkg)
Remove-DeviceTempFiles
