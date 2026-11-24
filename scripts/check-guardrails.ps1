# Deterministic guardrail checks for privacy and clinical-safety rules.
# Exit code 1 when a violation is found, 0 otherwise.

$root = Split-Path -Parent $PSScriptRoot
$scanDirs = @('app', 'core', 'feature') | ForEach-Object { Join-Path $root $_ } | Where-Object { Test-Path $_ }

if (-not $scanDirs) {
    Write-Output 'No source directories yet. Nothing to check.'
    exit 0
}

$files = Get-ChildItem -Path $scanDirs -Recurse -File -Include *.kt, *.xml |
    Where-Object { $_.FullName -notmatch '[\\/](build|\.gradle)[\\/]' -and $_.FullName -notmatch '[\\/]src[\\/](test|androidTest)[\\/]' }

$rules = @(
    @{ Name = 'Sensitive data in logs'
       Pattern = '(?i)(Log\.[dviwe]|Timber\.[dviwe]|println)\s*\(.*(latitude|longitude|location|payload|plaintext|privateKey|keyset|secret)' },
    @{ Name = 'Hard-coded secret'
       Pattern = '(?i)(api[_-]?key|secret|password|token)\s*=\s*"[^"]{8,}"' },
    @{ Name = 'Forbidden health claim in text'
       Pattern = '(?i)(you are safe|is safe|confirmed safe|is injured|is dead|deceased|est[aá] a salvo|est[aá] herid[oa]|fallecid[oa])' }
)

$violations = @()
foreach ($file in $files) {
    $lineNo = 0
    foreach ($line in Get-Content -LiteralPath $file.FullName) {
        $lineNo++
        foreach ($rule in $rules) {
            if ($line -match $rule.Pattern) {
                $relative = $file.FullName.Substring($root.Length + 1)
                $violations += "$($rule.Name): ${relative}:$lineNo"
            }
        }
    }
}

if ($violations.Count -gt 0) {
    [Console]::Error.WriteLine('Guardrail violations (see .kiro/steering/security-privacy.md and clinical-safety.md):')
    $violations | ForEach-Object { [Console]::Error.WriteLine("  $_") }
    exit 1
}

Write-Output 'Guardrails OK.'
exit 0
