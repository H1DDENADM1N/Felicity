<#
.SYNOPSIS
    L3 orchestrator - three cold rounds of the #224 rapid-skip ANR reproduction (plan §6).

.DESCRIPTION
    Per round: cold start (force-stop -> launch -> full-screen player -> PLAYING), then
    300 NEXT presses at 200 ms via anr-repro.ps1 (which reports the track-advance gate, the
    achieved cadence, RSS/HWM and the ANR count), then anr-collect.ps1 + anr-summarize.py for
    the am_anr double confirmation and the GC-wait verdict, and finally an aggregated verdict.

    Hard gates per round (plan §6.3): ANR = 0, track advance gate PASS, same PID.
    DIAG-224 art requests exist only on debug builds; on a release install the art gate is
    reported as SKIP. VmHWM <= 800 MB is the stretch goal - recorded, never a gate.

.EXAMPLE
    pwsh -File tools/regression/run-l3-anr.ps1 -Rounds 3 -Iterations 300 -IntervalMs 200 `
         -OutDir dist/regression/l3
#>
param(
    [int]$Rounds = 3,
    [int]$Iterations = 300,
    [int]$IntervalMs = 200,
    [string]$Package = "app.simple.felicity",
    [string]$OutDir = "dist/regression/l3",
    [int]$MiniPlayerX = 636,
    [int]$MiniPlayerY = 2674,
    [switch]$SkipSummarize
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

Test-AdbDevice | Out-Null
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }

$screenT = Set-ScreenAwake
$results = @()
try {
    for ($r = 1; $r -le $Rounds; $r++) {
        Write-Output ""
        Write-Output "################################################################"
        Write-Output "# L3 round $r / $Rounds"
        Write-Output "################################################################"
        $prefix = Join-Path $OutDir ("anr-224-225-r{0}" -f $r)
        $roundDir = Split-Path -Parent $prefix

        $procId = $null
        $console = ""
        try {
            Write-Output "Cold start (force-stop -> launch -> open player -> PLAY)..."
            $procId = Invoke-ColdStart -Package $Package -OpenPlayer `
                -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY
            Write-Output "PID at start: $procId"

            $console = (& (Join-Path $PSScriptRoot "anr-repro.ps1") `
                -Iterations $Iterations -IntervalMs $IntervalMs -Package $Package `
                -OutPrefix $prefix | Out-String)
            $console | Set-Content -Path "$prefix-console.txt"
            Write-Output $console

            # --- ANR double confirmation: traces + the authoritative am_anr event log ---------------
            $traceDir = "$prefix-traces"
            & (Join-Path $PSScriptRoot "anr-collect.ps1") -Package $Package -ProcessId ([int]$procId) `
                -OutDir $traceDir -Count 20 | Tee-Object -Variable collectLog
            ($collectLog -join "`n") | Set-Content -Path "$prefix-collect.txt"

            if (-not $SkipSummarize -and (Test-Path $traceDir)) {
                $hasTraces = @(Get-ChildItem $traceDir -ErrorAction SilentlyContinue |
                    Where-Object { $_.Name -match '^anr_' -and $_.Name -ne 'am_anr-events.txt' }).Count
                if ($hasTraces -gt 0) {
                    python -I (Join-Path $PSScriptRoot "anr-summarize.py") $traceDir --summary-only 2>&1 |
                        Tee-Object -Variable sumLog | Out-Null
                    ($sumLog -join "`n") | Set-Content -Path "$prefix-anrsummary.txt"
                    Write-Output ($sumLog -join "`n")
                }
            }
        } catch {
            # One broken round must not hide the verdicts of the others: record it as a failed
            # round and keep going.
            $console += "`nERROR in round ${r}: $($_.Exception.Message)`n"
            Write-Output "ERROR in round ${r}: $($_.Exception.Message)"
            $console | Set-Content -Path "$prefix-console.txt"
        }

        $parsed = Read-AnrConsoleResult -ConsoleText $console
        if ($console -match 'ERROR in round') {
            # No console verdict was produced, so none of the gates can be trusted as passed.
            $parsed.AnrPass = $false
        }
        $results += [pscustomobject]@{ Round = $r; Prefix = $prefix; Result = $parsed; Pid0 = $procId }
    }
}
finally {
    Restore-Screen $screenT
}

# --- aggregate -----------------------------------------------------------------------------------
Write-Output ""
Write-Output "=== L3 summary (plan §6.3: ANR 0/0/0, advance gate PASS every round, PID stable) ==="
$lines = @()
$allPass = $true
foreach ($res in $results) {
    $p = $res.Result
    $roundOk = $p.AnrPass -and $p.PidPass -and $p.AdvanceGatePass
    if (-not $roundOk) { $allPass = $false }
    $artText = if ($null -ne $p.ArtMax) { "artMax=$($p.ArtMax)" } else { "art=? (release build: DIAG-224 absent)" }
    $lines += ("round {0}: ANR {1}  PID {2}  advanceGate {3}  advance=+{4}{5}  HWM {6}MB  {7}" -f `
        $res.Round,
        ($(if ($p.AnrPass) { "PASS" } else { "FAIL" })),
        ($(if ($p.PidPass) { "PASS" } else { "FAIL" })),
        ($(if ($p.AdvanceGatePass) { "PASS" } else { "FAIL" })),
        $p.Advance, ($(if ($p.Wrapped) { " (wrapped)" } else { "" })),
        $p.HwmMb, $artText)
    if ($null -ne $p.ArtMax -and $p.ArtMax -gt 1) {
        # Plan §6.3: art requests per skip within a burst must be 1 (R1 debounce). Only visible
        # on debug builds; a release install reports "art=?" and this gate is skipped.
        $lines += "  !! art requests per transition = $($p.ArtMax) (>1) - R1 debounce regressed (debug build gate)"
        $allPass = $false
    }
}
$lines += "L3 OVERALL: $(if ($allPass) { 'PASS' } else { 'FAIL' })  (rounds=$Rounds x $Iterations @ ${IntervalMs}ms)"
$lines | ForEach-Object { Write-Output $_ }
$lines | Set-Content -Path (Join-Path $OutDir "l3-summary.txt")

exit $(if ($allPass) { 0 } else { 1 })
