# Resilience check: with Kafka stopped, uploads must still succeed and the SOS event must wait in the
# PostgreSQL outbox. After Kafka starts again, the backlog must drain on its own (README claim).
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path "$PSScriptRoot\..\..").Path
$compose = "$repo\docker\compose.yaml"
$envMap = @{}; Get-Content "$repo\docker\.env" | ForEach-Object { if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') { $envMap[$Matches[1]] = $Matches[2] } }
$auth = @{ Authorization = "Bearer $($envMap.DASHBOARD_TOKEN)" }
function Summary { Invoke-RestMethod http://127.0.0.1:8181/api/v1/dashboard/summary -Headers $auth -TimeoutSec 30 }
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "$env:USERPROFILE\.jdks\jdk-21.0.13.1+2" }
$t0 = Get-Date

$s0 = Summary
"before:          activeSos=$($s0.activeSos) outboxPending=$($s0.outboxPending)"
docker compose -f $compose stop kafka *> $null
"kafka stopped"

# A phone uploads an SOS (plus sighting and ACK) while Kafka is down.
Push-Location $repo
& .\gradlew.bat :backend:liveTest --console=plain *> "$env:TEMP\afterlight-live-kafka-down.log"
$liveExit = $LASTEXITCODE
Pop-Location
"liveTest while Kafka is DOWN: exit=$liveExit (0 = upload and dashboard worked)"
$s1 = Summary
"during outage:   activeSos=$($s1.activeSos) outboxPending=$($s1.outboxPending)"
"backend docker health during outage: $(docker inspect --format '{{.State.Health.Status}}' afterlight-backend-1)"

docker compose -f $compose start kafka *> $null
for ($i = 0; $i -lt 60; $i++) { if ((docker inspect --format '{{.State.Health.Status}}' afterlight-kafka-1) -eq 'healthy') { break }; Start-Sleep 2 }
"kafka healthy again"
$sw = [Diagnostics.Stopwatch]::StartNew()
$drained = $false
for ($i = 0; $i -lt 150; $i++) { $s = Summary; if ($s.outboxPending -eq 0) { $drained = $true; break }; Start-Sleep 2 }
"outbox drained: $drained after $($sw.ElapsedMilliseconds) ms (pending now $($s.outboxPending))"

$since = [int]((Get-Date) - $t0).TotalSeconds + 5
$logs = docker compose -f $compose logs backend --since "${since}s" 2>&1
"backend ERROR lines in the window: $(@($logs | Select-String ' ERROR ').Count)"
"backend WARN lines in the window:  $(@($logs | Select-String ' WARN ').Count)"
"--- last relay or Kafka related lines ---"
$logs | Select-String -Pattern 'outbox|relay|kafka|publish|producer' | Select-Object -Last 6 | ForEach-Object { $_.Line.Substring(0, [Math]::Min(230, $_.Line.Length)) }
