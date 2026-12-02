# Runs a Gradle invocation for afterlight-rescue with JDK 21 and the Android SDK, logging to TEMP.
param([string]$Name, [string]$TaskLine)
$Tasks = $TaskLine -split '\s+'
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "$env:USERPROFILE\.jdks\jdk-21.0.13.1+2" }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk" }
$log = Join-Path $env:TEMP "afterlight-$Name.log"
Set-Location (Resolve-Path "$PSScriptRoot\..\..").Path
& .\gradlew.bat @Tasks --continue --console=plain *> $log
"EXIT=$LASTEXITCODE" | Out-File -Append -Encoding utf8 $log
