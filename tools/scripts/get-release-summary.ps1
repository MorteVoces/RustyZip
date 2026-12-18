param(
    [string]$Tag = "v0.0.0",
    [string]$ChangelogPath = "CHANGELOG.md"
)

if (-not (Test-Path $ChangelogPath)) {
    Write-Output "Release $Tag"
    exit 0
}

$lines = Get-Content -Path $ChangelogPath -Encoding UTF8
$inLatest = $false
$hasAdded = $false
$hasFixed = $false
$titles = New-Object System.Collections.Generic.List[string]

foreach ($raw in $lines) {
    $line = $raw.Trim()
    if ($line -match '^##\s+\[') {
        if ($inLatest) { break }
        $inLatest = $true
        continue
    }
    if (-not $inLatest) { continue }

    if ($line -match '^###\s+Added') { $hasAdded = $true; continue }
    if ($line -match '^###\s+Fixed') { $hasFixed = $true; continue }

    if ($line -match '^-\s+\*\*(.+?)\*\*' -and $titles.Count -lt 3) {
        $t = $Matches[1].Trim().TrimEnd(':').Trim()
        # Strip backticks, double quotes, and trailing parentheticals to keep commit title clean & cmd-safe
        $t = $t.Replace('`', '').Replace('"', '')
        $t = ($t -replace '\s*\([^)]*\)\s*$', '').Trim()
        if ($t.Length -gt 0) {
            $titles.Add($t)
        }
    }
}

if ($titles.Count -eq 0) {
    Write-Output "Release $Tag"
    exit 0
}

$prefix = if ($hasAdded) { "Feat" } elseif ($hasFixed) { "Fix" } else { "Release" }
$msg = ""
for ($take = $titles.Count; $take -ge 1; $take--) {
    $slice = $titles.GetRange(0, $take)
    $summary = if ($take -eq 1) {
        $slice[0]
    } elseif ($take -eq 2) {
        "$($slice[0]) & $($slice[1])"
    } else {
        "$($slice[0]), $($slice[1]) & $($slice[2])"
    }
    $candidate = "${prefix}(${Tag}): ${summary}"
    if ($candidate.Length -le 110 -or $take -eq 1) {
        $msg = $candidate
        break
    }
}
if ($msg.Length -gt 120) {
    $msg = $msg.Substring(0, 117).TrimEnd() + "..."
}

Write-Output $msg
