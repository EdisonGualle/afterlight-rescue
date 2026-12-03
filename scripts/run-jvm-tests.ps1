param(
    # Every argument is a Gradle task. ValueFromRemainingArguments keeps all of them when a hook
    # passes several tasks with -File; a plain [string[]] parameter silently kept only the first.
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Tasks
)
if (-not $Tasks) { $Tasks = @('test') }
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
