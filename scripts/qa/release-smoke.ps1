# Smoke test of the REAL minified release build (R8 with only the repository's release rules),
# signed locally with the debug key so the emulator accepts it. Drives the main flows by UI automation,
# because the Compose test harness itself breaks under R8 (the extra rules for that run are in app/proguard-test-release.pro).
# Always restores the debug app with clean data at the end.
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
. "$PSScriptRoot\ui-lib.ps1"
$repo = (Resolve-Path "$PSScriptRoot\..\..").Path
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "$env:USERPROFILE\.jdks\jdk-21.0.13.1+2" }; $env:Path = "$env:JAVA_HOME\bin;$env:Path"
$results = [ordered]@{}
function Step([string]$Name, [scriptblock]$Body) {
    try { & $Body; $results[$Name] = 'PASS' }
    catch { $results[$Name] = "FAIL: $($_.Exception.Message)"; Save-Screenshot ('release-fail-' + ($Name -replace '\W', '') + '.png') | Out-Null }
}
try {
    $bt = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools" -Directory | Sort-Object { [version]($_.Name -replace '-.*', '') } -Descending | Select-Object -First 1
    $unsigned = Get-Item "$repo\app\build\outputs\apk\release\app-release-unsigned.apk"
    "minified APK: $([math]::Round($unsigned.Length / 1MB, 2)) MB (debug APK: $([math]::Round((Get-Item "$repo\app\build\outputs\apk\debug\app-debug.apk").Length / 1MB, 2)) MB)"
    $signed = "$qa\app-release-minified-qa.apk"
    & (Join-Path $bt.FullName 'apksigner.bat') sign --ks "$env:USERPROFILE\.android\debug.keystore" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $signed $unsigned.FullName
    if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
    "signed locally with build-tools $($bt.Name)"
    & $adb logcat -b crash -c
    "install: " + ((& $adb install -r $signed 2>&1) | Select-Object -Last 1)
    & $adb shell pm clear $pkg | Out-Null
    Grant-RadioPermissions
    'installed build is debuggable: ' + [bool](& $adb shell dumpsys package $pkg | Select-String -SimpleMatch 'DEBUGGABLE' -Quiet)
    & $adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>&1 | Out-Null
    Start-Sleep 3

    Step 'simulation: metro scenario reaches the rescuer' {
        Invoke-Tap (Wait-Anywhere 'A asks for help' 30 -Exact)
        Invoke-Tap (Wait-Anywhere 'A and B meet' 15 -Exact)
        Invoke-Tap (Wait-Anywhere 'B and C meet' 15 -Exact)
        $null = Wait-Anywhere 'SOS from Ana' 20 -Exact
        Save-Screenshot 'release-1-simulation.png' | Out-Null
    }
    Step 'real mode: SOS countdown, sealing and storage' {
        Invoke-Tap (Wait-Text 'Real' 15)
        Start-Sleep 1
        $role = Find-Anywhere 'I may need help (person)' -Exact
        if ($role) { Invoke-Tap $role }
        Invoke-Tap (Wait-Anywhere 'SOS' 20 -Exact)
        $null = Wait-Text 'Sending SOS in' 6 -Contains
        $null = Wait-Anywhere 'Saved on this phone: At' 30
        Save-Screenshot 'release-2-sos-saved.png' | Out-Null
    }
    Step 'relay: foreground service and Nearby start' {
        if (-not (Find-Anywhere 'Turn off relay' -Exact)) { Invoke-Tap (Wait-Anywhere 'Turn on relay' 20 -Exact) }
        $null = Wait-Anywhere 'Relay on' 20
        $null = Wait-Anywhere 'node started as AL-' 30
    }
    Step 'relay: stops cleanly' {
        Invoke-Tap (Wait-Anywhere 'Turn off relay' 20 -Exact)
        $null = Wait-Anywhere 'Relay off' 20 -Exact
    }
    $crash = Get-CrashLines
    $results['no crash in logcat'] = if ($crash.Count -eq 0) { 'PASS' } else { "FAIL: $($crash.Count) crash lines: " + (Short ($crash -join ' | ') 400) }
    $results['process still alive'] = if ([bool](& $adb shell pidof $pkg)) { 'PASS' } else { 'FAIL' }
    '--- R8 smoke results ---'
    $results.GetEnumerator() | ForEach-Object { '{0,-50} {1}' -f $_.Key, $_.Value }
}
finally {
    'restore debug app: ' + ((& $adb install -r "$repo\app\build\outputs\apk\debug\app-debug.apk" 2>&1) | Select-Object -Last 1)
    & $adb shell pm clear $pkg | Out-Null
    Remove-DeviceTempFiles
    'debug app restored with clean data'
}
