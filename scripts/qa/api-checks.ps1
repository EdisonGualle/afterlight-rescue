# Black-box checks against the running AFTERLIGHT Docker stack.
# Only sends test requests; it never changes configuration. Results go to %TEMP%\afterlight-api-checks.json.
# Status meaning: PASS = behaves as documented, FAIL = contradicts docs or requirements,
# RISK = works as coded but is a security or robustness gap, INFO = observation only.
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path "$PSScriptRoot\..\..").Path
$envMap = @{}
Get-Content "$repo\docker\.env" | ForEach-Object { if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') { $envMap[$Matches[1]] = $Matches[2] } }
$B = "http://127.0.0.1:$($envMap.BACKEND_PORT)"
$D = "http://127.0.0.1:$($envMap.DASHBOARD_PORT)"
$T = $envMap.DASHBOARD_TOKEN
$sync = "$B/api/v1/sync/messages"
$results = [System.Collections.Generic.List[object]]::new()

function Call([string]$method, [string]$url, $body = $null, [hashtable]$headers = @{}, [string]$contentType = 'application/json') {
    $p = @{ Method = $method; Uri = $url; Headers = $headers; SkipHttpErrorCheck = $true; TimeoutSec = 120 }
    if ($null -ne $body) { $p.Body = $body; $p.ContentType = $contentType }
    Invoke-WebRequest @p
}
# Actuator answers application/vnd.spring-boot.actuator.v3+json, which PowerShell returns as bytes.
function Text($response) { if ($response.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($response.Content) } else { [string]$response.Content } }
function Add([string]$id, [string]$status, [string]$check, [string]$detail) {
    $results.Add([pscustomobject]@{ Id = $id; Status = $status; Check = $check; Detail = $detail })
}
function Run([string]$id, [string]$check, [scriptblock]$test) {
    try { $r = & $test; Add $id $r[0] $check $r[1] } catch { Add $id 'FAIL' $check "EXCEPTION: $($_.Exception.Message)" }
}
function Expect([int]$expected, $response) {
    if ([int]$response.StatusCode -eq $expected) { 'PASS', "HTTP $($response.StatusCode)" } else { 'FAIL', "expected $expected, got $($response.StatusCode): $($response.Content)" }
}
function B64([int]$bytes) { $b = New-Object byte[] $bytes; [Security.Cryptography.RandomNumberGenerator]::Fill($b); [Convert]::ToBase64String($b) }
function Env([string]$header = 'AAAA', [string]$payload = '', [string]$signature = 'AAAA', $hop = 0) {
    '{"headerBytes":"' + $header + '","encryptedPayload":"' + $payload + '","signature":"' + $signature + '","hopCount":' + $hop + '}'
}
function PortOpen([int]$port) {
    $c = [Net.Sockets.TcpClient]::new()
    try { $c.ConnectAsync('127.0.0.1', $port).Wait(1500) -and $c.Connected } catch { $false } finally { $c.Dispose() }
}
$auth = @{ Authorization = "Bearer $T" }

# A. Health and exposure
Run 'A1' 'GET /actuator/health returns UP' { $r = Call GET "$B/actuator/health"; $t = Text $r; if ($r.StatusCode -eq 200 -and $t -match '"status":"UP"') { 'PASS', $t } else { 'FAIL', "$($r.StatusCode) $t" } }
Run 'A2' 'Sensitive actuator endpoints are not exposed' {
    $open = foreach ($ep in 'env', 'beans', 'configprops', 'metrics', 'heapdump', 'loggers', 'mappings', 'threaddump', 'scheduledtasks', 'info') { $s = [int](Call GET "$B/actuator/$ep").StatusCode; if ($s -ne 404) { "$ep=$s" } }
    if ($open) { 'FAIL', ($open -join ', ') } else { 'PASS', '10 endpoints probed, all 404' }
}
Run 'A3' 'Stack PostgreSQL and Kafka are not published to the host' {
    $pub = @(); foreach ($s in @(@('db', 5432), @('kafka', 9092))) { $p = (docker compose -f "$repo\docker\compose.yaml" port $s[0] $s[1] 2>$null) -join ''; if ($p -match ':[1-9]\d*$' -and $p -notmatch 'invalid') { $pub += "$($s[0])=$p" } }
    $note = if (PortOpen 5432) { '; note: a host PostgreSQL outside Docker listens on 5432' } else { '' }
    if ($pub) { 'FAIL', "published: $($pub -join ', ')" } else { 'PASS', "db and kafka have no published ports$note" }
}
Run 'A4' 'Backend is published on 127.0.0.1 only' { $p = (docker compose -f "$repo\docker\compose.yaml" port backend 8080) -join ' '; if ($p -match '^127\.0\.0\.1:') { 'PASS', $p } else { 'RISK', $p } }

# B. Sync API input validation
Run 'B1' 'Empty batch is rejected with 400' { Expect 400 (Call POST $sync '{"envelopes":[]}') }
Run 'B2' '101 envelopes are rejected with 400 (README claim, no automated test)' { $many = (1..101 | ForEach-Object { Env }) -join ','; Expect 400 (Call POST $sync ('{"envelopes":[' + $many + ']}')) }
Run 'B3' 'Unknown field is rejected with 400' { Expect 400 (Call POST $sync ('{"envelopes":[' + (Env) + '],"extra":1}')) }
Run 'B4' 'Syntactically broken JSON returns 400 without a stack trace' { $r = Call POST $sync '{"envelopes":[{'; if ($r.StatusCode -eq 400 -and $r.Content -notmatch 'Exception|at [a-z]+\.') { 'PASS', "HTTP 400 body=$($r.Content)" } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'B5' 'Wrong content type returns 415' { Expect 415 (Call POST $sync 'hello' @{} 'text/plain') }
Run 'B6' 'hopCount -1 and 256 are rejected with 400' { $a = [int](Call POST $sync ('{"envelopes":[' + (Env -hop -1) + ']}')).StatusCode; $b = [int](Call POST $sync ('{"envelopes":[' + (Env -hop 256) + ']}')).StatusCode; if ($a -eq 400 -and $b -eq 400) { 'PASS', '-1=>400, 256=>400' } else { 'FAIL', "-1=>$a, 256=>$b" } }
Run 'B7' 'headerBytes longer than 512 chars is rejected with 400' { Expect 400 (Call POST $sync ('{"envelopes":[' + (Env -header ('A' * 516)) + ']}')) }
Run 'B8' 'Invalid Base64 item is REJECTED and the batch still answers 200' { $r = Call POST $sync ('{"envelopes":[' + (Env -header '!!!!') + ']}'); if ($r.StatusCode -eq 200 -and $r.Content -match 'REJECTED') { 'PASS', $r.Content } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'B9' 'Valid Base64 but garbage header is REJECTED' { $r = Call POST $sync ('{"envelopes":[' + (Env -header (B64 48) -signature (B64 64)) + ']}'); if ($r.StatusCode -eq 200 -and $r.Content -match 'REJECTED') { 'PASS', $r.Content } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'B10' 'GET on the sync endpoint returns 405' { Expect 405 (Call GET $sync) }
Run 'B11' '10 MB request body: size cap before parsing?' {
    $sw = [Diagnostics.Stopwatch]::StartNew(); $r = Call POST $sync ('{"envelopes":[' + (Env -header ('A' * 10MB)) + ']}'); $sw.Stop()
    if ($r.StatusCode -eq 413) { 'PASS', "413 in $($sw.ElapsedMilliseconds) ms" } else { 'RISK', "no body-size cap: server parsed 10 MB and answered $($r.StatusCode) after $($sw.ElapsedMilliseconds) ms" }
}

# C. Registration API
$validContact = '{"name":"Test","phone":"+593991234567"}'
function RegBody($key, $challenge, $sig, $name = 'QA', $contacts = $validContact) { '{"signingKey":"' + $key + '","challenge":"' + $challenge + '","signature":"' + $sig + '","displayName":"' + $name + '","contacts":[' + $contacts + ']}' }
Run 'C1' 'Challenge endpoint returns a 56-byte challenge' { $r = Call POST "$B/api/v1/users/challenge"; $len = [Convert]::FromBase64String(($r.Content | ConvertFrom-Json).challenge).Length; if ($r.StatusCode -eq 200 -and $len -eq 56) { 'PASS', "56 bytes" } else { 'FAIL', "$($r.StatusCode) len=$len" } }
Run 'C2' 'Invalid phone number is rejected with 400' { Expect 400 (Call POST "$B/api/v1/users" (RegBody (B64 32) (B64 56) (B64 64) 'QA' '{"name":"Test","phone":"0991234567"}')) }
Run 'C3' 'Bad Base64 key returns 400 INVALID_REQUEST' { $r = Call POST "$B/api/v1/users" (RegBody '@@@@' (B64 56) (B64 64)); if ($r.StatusCode -eq 400 -and $r.Content -match 'INVALID_REQUEST') { 'PASS', $r.Content } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'C4' 'Forged challenge returns 401 INVALID_CHALLENGE' { $r = Call POST "$B/api/v1/users" (RegBody (B64 32) (B64 56) (B64 64)); if ($r.StatusCode -eq 401 -and $r.Content -match 'INVALID_CHALLENGE') { 'PASS', $r.Content } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'C5' 'Real challenge with a forged signature returns 401 INVALID_SIGNATURE' { $ch = ((Call POST "$B/api/v1/users/challenge").Content | ConvertFrom-Json).challenge; $r = Call POST "$B/api/v1/users" (RegBody (B64 32) $ch (B64 64)); if ($r.StatusCode -eq 401 -and $r.Content -match 'INVALID_SIGNATURE') { 'PASS', $r.Content } else { 'FAIL', "$($r.StatusCode) $($r.Content)" } }
Run 'C6' 'Zero contacts and six contacts are rejected with 400' { $a = [int](Call POST "$B/api/v1/users" (RegBody (B64 32) (B64 56) (B64 64) 'QA' '')).StatusCode; $b = [int](Call POST "$B/api/v1/users" (RegBody (B64 32) (B64 56) (B64 64) 'QA' ((1..6 | ForEach-Object { $validContact }) -join ','))).StatusCode; if ($a -eq 400 -and $b -eq 400) { 'PASS', '0=>400, 6=>400' } else { 'FAIL', "0=>$a, 6=>$b" } }

# D. Dashboard authentication
Run 'D1' 'Dashboard API without a token returns 401' { Expect 401 (Call GET "$D/api/v1/dashboard/sos") }
Run 'D2' 'Dashboard API with a wrong token returns 401' { Expect 401 (Call GET "$D/api/v1/dashboard/sos" $null @{ Authorization = 'Bearer wrong-token' }) }
Run 'D3' 'Dashboard API with the right token returns 200' { Expect 200 (Call GET "$D/api/v1/dashboard/sos" $null $auth) }
Run 'D4' 'Token without the Bearer prefix' { $s = [int](Call GET "$D/api/v1/dashboard/sos" $null @{ Authorization = $T }).StatusCode; 'INFO', "bare token => $s (lenient parsing)" }
Run 'D5' 'Dashboard API reachable on the backend port, bypassing nginx' { $s = [int](Call GET "$B/api/v1/dashboard/summary" $null $auth).StatusCode; if ($s -eq 200) { 'RISK', '8180 serves the dashboard API too; with BACKEND_BIND=0.0.0.0 it is on the LAN over plain HTTP' } else { 'PASS', "HTTP $s" } }
Run 'D6' 'limit is coerced (100000) and non-numeric limit returns 400' { $big = Call GET "$D/api/v1/dashboard/sos?limit=100000" $null $auth; $bad = [int](Call GET "$D/api/v1/dashboard/sos?limit=abc" $null $auth).StatusCode; if ($big.StatusCode -eq 200 -and $bad -eq 400) { 'PASS', "100000=>200, abc=>400" } else { 'FAIL', "100000=>$($big.StatusCode), abc=>$bad" } }
Run 'D7' 'Dashboard responses contain no phone numbers' { $body = (Call GET "$D/api/v1/dashboard/sos?limit=200" $null $auth).Content + (Call GET "$D/api/v1/dashboard/summary" $null $auth).Content; if ($body -match '\+\d{7,15}') { 'FAIL', 'phone-like value found' } else { 'PASS', 'no E.164 values' } }
Run 'D8' 'Wrong-token brute force is not throttled' { $codes = 1..50 | ForEach-Object { [int](Call GET "$D/api/v1/dashboard/summary" $null @{ Authorization = "Bearer guess$_" }).StatusCode } | Group-Object | ForEach-Object { "$($_.Name)x$($_.Count)" }; if (($codes -join ' ') -match '429') { 'PASS', ($codes -join ' ') } else { 'RISK', "50 wrong tokens: $($codes -join ' '), no lockout or 429" } }

# E. Web hardening
Run 'E1' 'Dashboard page sends CSP with frame-ancestors none' { $r = Call GET "$D/"; $csp = "$($r.Headers['Content-Security-Policy'])"; if ($r.StatusCode -eq 200 -and $csp -match "default-src 'self'" -and $csp -match "frame-ancestors 'none'") { 'PASS', $csp } else { 'FAIL', "$($r.StatusCode) CSP=$csp" } }
Run 'E2' 'nosniff and no-referrer headers' { $r = Call GET "$D/"; $n = "$($r.Headers['X-Content-Type-Options'])"; $ref = "$($r.Headers['Referrer-Policy'])"; if ($n -eq 'nosniff' -and $ref -eq 'no-referrer') { 'PASS', "nosniff, no-referrer" } else { 'FAIL', "nosniff=$n referrer=$ref" } }
Run 'E3' 'Server header hides the nginx version' { $s = "$((Call GET "$D/").Headers['Server'])"; if ($s -match '\d') { 'FAIL', $s } else { 'PASS', "Server: $s" } }
Run 'E4' 'Permissions-Policy and HSTS headers' { $h = (Call GET "$D/").Headers; $miss = @(); if (-not $h['Permissions-Policy']) { $miss += 'Permissions-Policy' }; if (-not $h['Strict-Transport-Security']) { $miss += 'HSTS (needs TLS first)' }; if ($miss) { 'RISK', "missing: $($miss -join ', ')" } else { 'PASS', 'present' } }
Run 'E5' 'CORS preflight from a foreign origin is not allowed' { $r = Call OPTIONS $sync $null @{ Origin = 'https://evil.example'; 'Access-Control-Request-Method' = 'POST' }; $acao = "$($r.Headers['Access-Control-Allow-Origin'])"; if ($acao) { 'FAIL', "ACAO=$acao" } else { 'PASS', "HTTP $($r.StatusCode), no Access-Control-Allow-Origin" } }
Run 'E6' 'Path traversal through nginx does not reach actuator' { $r = Call GET "$D/api/v1/dashboard/../../actuator/env"; if ($r.Content -match 'propertySources|activeProfiles') { 'FAIL', 'actuator env leaked' } else { 'PASS', "HTTP $($r.StatusCode), no actuator data" } }
Run 'E7' 'Sync API is not reachable through the dashboard port' { $s = [int](Call POST "$D/api/v1/sync/messages" '{}').StatusCode; if ($s -in 404, 405) { 'PASS', "HTTP $s" } else { 'FAIL', "HTTP $s" } }

# F. Abuse resistance
Run 'F1' '300 parallel uploads: is there any rate limit?' {
    $client = [Net.Http.HttpClient]::new(); $sw = [Diagnostics.Stopwatch]::StartNew()
    $tasks = 1..300 | ForEach-Object { $client.PostAsync($sync, [Net.Http.StringContent]::new('{"envelopes":[]}', [Text.Encoding]::UTF8, 'application/json')) }
    [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]$tasks); $sw.Stop()
    $codes = ($tasks | ForEach-Object { [int]$_.Result.StatusCode } | Group-Object | ForEach-Object { "$($_.Name)x$($_.Count)" }) -join ' '; $client.Dispose()
    if ($codes -match '429') { 'PASS', $codes } else { 'RISK', "no throttling: $codes in $($sw.ElapsedMilliseconds) ms" }
}
Run 'F2' '100 challenges from one client: is there any rate limit?' { $codes = (1..100 | ForEach-Object { [int](Call POST "$B/api/v1/users/challenge").StatusCode } | Group-Object | ForEach-Object { "$($_.Name)x$($_.Count)" }) -join ' '; if ($codes -match '429') { 'PASS', $codes } else { 'RISK', "no throttling: $codes" } }

# G. Privacy: do rejected personal values reach the backend log? (security-privacy R8.2)
Run 'G1' 'Rejected registration values are not written to the backend log' {
    $marker = 'PIIQA' + [guid]::NewGuid().ToString('N').Substring(0, 12)
    $null = Call POST "$B/api/v1/users" (RegBody (B64 32) (B64 56) (B64 64) ($marker + ('x' * 70)) ('{"name":"' + $marker + 'name","phone":"' + $marker + 'phone"}'))
    Start-Sleep 2
    $hits = @(docker compose -f "$repo\docker\compose.yaml" logs backend --since 2m 2>&1 | Select-String -SimpleMatch $marker)
    if ($hits.Count -gt 0) { 'FAIL', "$($hits.Count) log line(s) contain the rejected name/phone, e.g.: $($hits[0].Line.Substring(0, [Math]::Min(260, $hits[0].Line.Length)))" } else { 'PASS', 'marker not found in logs' }
}
Run 'G2' 'Oversized encrypted payload is not echoed into the backend log' {
    $marker = 'PAYQA' + [guid]::NewGuid().ToString('N').Substring(0, 12)
    $null = Call POST $sync ('{"envelopes":[' + (Env -payload ($marker + ('A' * 22100))) + ']}')
    Start-Sleep 2
    $hits = @(docker compose -f "$repo\docker\compose.yaml" logs backend --since 2m 2>&1 | Select-String -SimpleMatch $marker)
    if ($hits.Count -gt 0) { 'FAIL', "$($hits.Count) log line(s) echo the payload (line length $($hits[0].Line.Length) chars)" } else { 'PASS', 'marker not found in logs' }
}

Run 'Z1' 'Backend is still healthy after all checks' { $t = Text (Call GET "$B/actuator/health"); if ($t -match '"status":"UP"') { 'PASS', 'UP' } else { 'FAIL', $t } }

$results | ConvertTo-Json -Depth 3 | Set-Content -Encoding utf8 "$env:TEMP\afterlight-api-checks.json"
$results | Format-Table -AutoSize -Wrap Id, Status, Check, Detail | Out-String -Width 250
($results | Group-Object Status | ForEach-Object { "$($_.Name)=$($_.Count)" }) -join '  '
