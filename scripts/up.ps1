# Starts the whole server stack (PostgreSQL, Kafka, backend, dashboard) with one command.
#   .\scripts\up.ps1           start or update
#   .\scripts\up.ps1 -Down     stop (data is kept)
# On first run it creates docker/.env with random secrets. Existing values are never changed;
# variables missing from an older docker/.env are appended.
param([switch]$Down)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$compose = Join-Path $root 'docker\compose.yaml'
$envFile = Join-Path $root 'docker\.env'

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Docker is not installed or not on PATH.' }
docker info --format '{{.ServerVersion}}' *> $null
if ($LASTEXITCODE -ne 0) { throw 'Docker is not running. Start Docker Desktop and try again.' }

if ($Down) {
    docker compose -f $compose down
    exit $LASTEXITCODE
}

function New-Secret([int]$bytes = 32) {
    $buffer = New-Object byte[] $bytes
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($buffer)
    [Convert]::ToBase64String($buffer)
}

$defaults = [ordered]@{
    POSTGRES_PASSWORD = { (New-Secret 24) -replace '[+/=]', '' }
    CONTACTS_KEY      = { New-Secret 32 }
    CHALLENGE_SECRET  = { New-Secret 32 }
    DASHBOARD_TOKEN   = { (New-Secret 24) -replace '[+/=]', '' }
    BACKEND_PORT      = { '8180' }
    BACKEND_BIND      = { '127.0.0.1' }
    DASHBOARD_PORT    = { '8181' }
}

$existing = @{}
if (Test-Path $envFile) {
    foreach ($line in Get-Content $envFile) {
        if ($line -match '^\s*([A-Z_][A-Z0-9_]*)=(.*)$') { $existing[$Matches[1]] = $Matches[2] }
    }
}
$added = @()
foreach ($name in $defaults.Keys) {
    if (-not $existing.ContainsKey($name) -or [string]::IsNullOrWhiteSpace($existing[$name]) -or $existing[$name] -eq 'change-me') {
        $existing[$name] = & $defaults[$name]
        $added += $name
    }
}
if ($added.Count -gt 0) {
    $keep = if (Test-Path $envFile) { Get-Content $envFile | Where-Object { -not ($_ -match '^\s*([A-Z_][A-Z0-9_]*)=' -and $added -contains $Matches[1]) } } else { @('# Created by scripts/up.ps1. Keep it private: it holds the server secrets.') }
    $lines = @($keep) + ($added | ForEach-Object { "$_=$($existing[$_])" })
    # UTF-8 without BOM: a BOM would corrupt the first variable name for docker compose.
    [IO.File]::WriteAllLines($envFile, [string[]]$lines, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "docker/.env: generated $($added -join ', ')"
}

docker compose -f $compose up -d --build --wait
if ($LASTEXITCODE -ne 0) {
    docker compose -f $compose ps
    throw 'The stack did not become healthy. See: docker compose -f docker/compose.yaml logs'
}

$backendPort = $existing['BACKEND_PORT']
$dashboardPort = $existing['DASHBOARD_PORT']
Write-Host ''
Write-Host 'AFTERLIGHT is up.'
Write-Host "  Backend API : http://127.0.0.1:$backendPort  (phones upload to /api/v1/sync/messages)"
Write-Host "  Dashboard   : http://127.0.0.1:$dashboardPort"
Write-Host "  Dashboard token: DASHBOARD_TOKEN in docker/.env"
Write-Host '  Stop        : .\scripts\up.ps1 -Down'
