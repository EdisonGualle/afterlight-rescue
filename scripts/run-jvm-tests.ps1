param(
    [string[]]$Tasks = @('test')
)

# Runs Gradle unit tests. Skips quietly until the Android project exists.
$root = Split-Path -Parent $PSScriptRoot
$gradlew = Join-Path $root 'gradlew.bat'

if (-not (Test-Path $gradlew)) {
    Write-Output 'Gradle wrapper not found yet. Skipping tests.'
    exit 0
}

Push-Location $root
try {
    & $gradlew @Tasks --console=plain -q
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
