<#
.SYNOPSIS
    Measures real line/branch coverage per module with Kover and writes a table.

.DESCRIPTION
    The regression suite could not answer "how much is tested" before this: there was no coverage
    instrumentation anywhere in the project, so every statement about coverage was an inference
    from test-case counts. Kover (applied in common.gradle) closes that hole.

    This runs `koverXmlReport` for every module and reads the JaCoCo-style counters out of
    build/reports/kover/report.xml. It re-runs the unit tests under the coverage agent, so it costs
    roughly what the U layer costs again - which is why it is opt-in and not part of `quick`.

    There is deliberately no threshold. A number nobody agreed on would either be trivially low
    (and ignored) or block work for the wrong reason. The gate here is only "the measurement ran":
    a module that produces no report is a FAIL, because silence is not coverage.

    Counters are additive across modules, so the totals below are the project's real totals - not
    an average of averages.

.EXAMPLE
    pwsh -File tools/regression/coverage.ps1
    pwsh -File tools/regression/coverage.ps1 -Module engine,repository
#>
param(
    [string[]]$Module = @(),
    [string]$JavaHome = "",
    [string]$OutDir = "dist/regression/coverage"
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$repoRoot = Get-RepoRoot
Set-Location $repoRoot

$Jdk = Resolve-Jdk -JavaHome $JavaHome
Write-Output "JAVA_HOME = $Jdk"
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }

# Every module that applies common.gradle carries the Kover plugin.
$allModules = @("shared", "core", "repository", "decorations", "engine",
        "preferences", "theme", "milkdrop", "music", "blur") |
    Where-Object { Test-Path (Join-Path $repoRoot "$_/build.gradle") }

$selected = if ($Module.Count -gt 0) {
    $allModules | Where-Object { $Module -contains $_ }
} else {
    $allModules
}
if (-not $selected) { throw "No matching module. Known: $($allModules -join ', ')" }

$tasks = $selected | ForEach-Object { ":$($_):koverXmlReport" }
Write-Output ""
Write-Output "=== coverage: $($selected -join ', ') ==="
$sw = [System.Diagnostics.Stopwatch]::StartNew()
& .\gradlew.bat @tasks "--no-daemon" "--no-configuration-cache" "--console=plain" 2>&1 |
    Tee-Object -Variable gradleLog | Out-Null
$gradleExit = $LASTEXITCODE
$sw.Stop()

Write-Output ""
Write-Output "=== coverage by module ==="
Write-Output ("{0,-13} {1,7} {2,7}   {3}" -f "module", "line", "branch", "lines covered / total")
Write-Output ("{0,-13} {1,7} {2,7}   {3}" -f "-------------", "-------", "-------", "---------------------")

$rows = @()
$totals = @{ LINE = @{ c = 0; t = 0 }; BRANCH = @{ c = 0; t = 0 }; METHOD = @{ c = 0; t = 0 } }
$missing = @()

foreach ($m in $selected) {
    $report = Join-Path $repoRoot "$m/build/reports/kover/report.xml"
    if (-not (Test-Path $report)) {
        $missing += $m
        Write-Output ("{0,-13} {1,7} {2,7}   {3}" -f $m, "-", "-", "NO REPORT (build failed or no tests)")
        continue
    }
    $doc = [xml](Get-Content $report -Raw)
    $counter = @{}
    foreach ($c in $doc.report.counter) {
        $type = $c.type
        $covered = [int]$c.covered
        $missed = [int]$c.missed
        $counter[$type] = @{ c = $covered; t = ($covered + $missed) }
        if ($totals.ContainsKey($type)) {
            $totals[$type].c += $covered
            $totals[$type].t += ($covered + $missed)
        }
    }
    $line = $counter["LINE"]
    $branch = $counter["BRANCH"]
    $linePct = if ($line.t -gt 0) { 100.0 * $line.c / $line.t } else { 0 }
    $branchPct = if ($branch.t -gt 0) { 100.0 * $branch.c / $branch.t } else { 0 }
    Write-Output ("{0,-13} {1,6:N1}% {2,6:N1}%   {3,5} / {4}" -f $m, $linePct, $branchPct, $line.c, $line.t)
    $rows += [pscustomobject]@{
        module    = $m
        linePct   = [math]::Round($linePct, 1)
        branchPct = [math]::Round($branchPct, 1)
        lines     = $line.c
        lineTotal = $line.t
    }
}

$totalLinePct = if ($totals.LINE.t -gt 0) { 100.0 * $totals.LINE.c / $totals.LINE.t } else { 0 }
$totalBranchPct = if ($totals.BRANCH.t -gt 0) { 100.0 * $totals.BRANCH.c / $totals.BRANCH.t } else { 0 }
Write-Output ("{0,-13} {1,7} {2,7}   {3}" -f "-------------", "-------", "-------", "---------------------")
Write-Output ("{0,-13} {1,6:N1}% {2,6:N1}%   {3,5} / {4}" -f "TOTAL", $totalLinePct, $totalBranchPct, $totals.LINE.c, $totals.LINE.t)

# --- report ---------------------------------------------------------------------------------------
$md = @("# Coverage - $(Get-Date -Format 'yyyy-MM-dd HH:mm')", "",
        "HEAD ``$((git rev-parse --short HEAD).Trim())`` - measured with Kover 0.9.11, no threshold.",
        "",
        "| module | line | branch | lines covered / total |",
        "| --- | --- | --- | --- |")
foreach ($r in $rows) {
    $md += ("| {0} | {1:N1}% | {2:N1}% | {3} / {4} |" -f $r.module, $r.linePct, $r.branchPct, $r.lines, $r.lineTotal)
}
$md += ("| **total** | **{0:N1}%** | **{1:N1}%** | **{2} / {3}** |" -f $totalLinePct, $totalBranchPct, $totals.LINE.c, $totals.LINE.t)
$md += ""
if ($missing.Count -gt 0) {
    $md += "No report for: $($missing -join ', ')."
    $md += ""
}
$md += "Read this as a floor, not a score: generated classes (``R``, ``BuildConfig``, Hilt, Parcelable"
$md += "plumbing) are counted as missed lines, and UI code cannot be reached from a host-side test at"
$md += "all. The useful signal is the shape - which packages sit at 0% while carrying real logic."

# A missing report means the measurement did not happen - that is the only thing gated here.
$verdict = if ($missing.Count -gt 0) { "FAIL" } elseif ($gradleExit -ne 0) { "FAIL" } else { "PASS" }
$md += ""
$md += ("COVERAGE OVERALL: {0}  (modules={1}, measured={2}, line={3:N1}%, branch={4:N1}%, {5:N0}s)" -f `
        $verdict, $selected.Count, $rows.Count, $totalLinePct, $totalBranchPct, $sw.Elapsed.TotalSeconds)
$md | Set-Content -Path (Join-Path $OutDir "coverage.md")

$rows | ConvertTo-Json -Depth 3 | Set-Content -Path (Join-Path $OutDir "coverage.json")

Write-Output ""
Write-Output "report: $(Join-Path $OutDir 'coverage.md')"
Write-Output $md[$md.Count - 1]
exit $(if ($verdict -eq "PASS") { 0 } else { 1 })
