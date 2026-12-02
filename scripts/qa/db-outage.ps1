# Resilience check: stop PostgreSQL, observe the backend, start it again and confirm recovery.
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path "$PSScriptRoot\..\..").Path
$compose = "$repo\docker\compose.yaml"
$envMap = @{}; Get-Content "$repo\docker\.env" | ForEach-Object { if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') { $envMap[$Matches[1]] = $Matches[2] } }
$auth = @{ Authorization = "Bearer $($envMap.DASHBOARD_TOKEN)" }
function Text($r) { if ($r.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($r.Content) } else { [string]$r.Content } }
function Probe([string]$label) {
    $h = Invoke-WebRequest http://127.0.0.1:8180/actuator/health -SkipHttpErrorCheck -TimeoutSec 30
    $rd = Invoke-WebRequest http://127.0.0.1:8180/actuator/health/readiness -SkipHttpErrorCheck -TimeoutSec 30
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $s = Invoke-WebRequest http://127.0.0.1:8181/api/v1/dashboard/summary -Headers $auth -SkipHttpErrorCheck -TimeoutSec 60; $sw.Stop()
    $c = Invoke-WebRequest http://127.0.0.1:8180/api/v1/users/challenge -Method POST -SkipHttpErrorCheck -TimeoutSec 30
    $docker = docker inspect --format '{{.State.Health.Status}}' afterlight-backend-1
    [pscustomobject]@{ Phase = $label; Health = "$($h.StatusCode) $(Text $h)"; Readiness = "$($rd.StatusCode) $(Text $rd)"; DashboardSummary = "$($s.StatusCode) in $($sw.ElapsedMilliseconds) ms"; Challenge = [int]$c.StatusCode; DockerHealth = $docker }
}
$rows = @()
$rows += Probe 'before'
docker compose -f $compose stop db *> $null
Start-Sleep 5
$rows += Probe 'db stopped +5s'
Start-Sleep 40
$rows += Probe 'db stopped +45s (4 healthcheck cycles)'
$err = (docker compose -f $compose logs backend --since 1m 2>&1 | Select-String -Pattern 'ERROR' | Measure-Object).Count
docker compose -f $compose start db *> $null
for ($i = 0; $i -lt 30; $i++) { if ((docker inspect --format '{{.State.Health.Status}}' afterlight-db-1) -eq 'healthy') { break }; Start-Sleep 2 }
$sw = [Diagnostics.Stopwatch]::StartNew()
for ($i = 0; $i -lt 60; $i++) { if ((Invoke-WebRequest http://127.0.0.1:8181/api/v1/dashboard/summary -Headers $auth -SkipHttpErrorCheck).StatusCode -eq 200) { break }; Start-Sleep 1 }
$recovery = $sw.ElapsedMilliseconds
$rows += Probe 'db started again'
$rows | Format-List
"backend ERROR log lines during outage: $err"
"dashboard recovered $recovery ms after the db became healthy"
