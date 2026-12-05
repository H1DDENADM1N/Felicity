<#
.SYNOPSIS
    L2 orchestrator - three cold rounds of the #213 OOM long-run (plan §5.2/§5.3).

.DESCRIPTION
    The #223 copy-on-cache race is sporadic, so the plan asks for at least 3 rounds x 200
    presses with a force-stop between rounds and a tombstone check per round. Each round runs
    stress-next-213.ps1 (which cold-starts, opens the player screen and judges itself); this
    script aggregates the three verdicts into one L2 summary.

.EXAMPLE
    pwsh -File tools/regression/run-l2-stress.ps1 -Rounds 3 -Iterations 200 -IntervalMs 2500 `
         -OutDir dist/regression/l2

.EXAMPLE
    # redo only round 3 (e.g. after an unrelated process disturbed it); the summary still
    # aggregates every round found on disk
    pwsh -File tools/regression/run-l2-stress.ps1 -StartRound 3 -Rounds 1 `
         -OutDir dist/regression/l2
#>
param(
    [int]$Rounds = 3,
    [int]$StartRound = 1,
    [int]$Iterations = 200,
    [int]$IntervalMs = 2500,
    [string]$Package = "app.simple.felicity",
    [string]$OutDir = "dist/regression/l2",
    [int]$MiniPlayerX = 636,
    [int]$MiniPlayerY = 2674,
    [int]$NativeGrowthLimitMb = 60,
    [int]$JavaHeapLimitMb = 350,
    [int]$NativePeakWarnMb = 196
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

Test-AdbDevice | Out-Null
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }

$screenT = Set-ScreenAwake
$results = @()
$lastRound = $StartRound + $Rounds - 1
try {
    for ($r = $StartRound; $r -le $lastRound; $r++) {
        Write-Output ""
        Write-Output "################################################################"
        Write-Output "# L2 round $r / $Rounds"
        Write-Output "################################################################"
        $prefix = Join-Path $OutDir ("stress-213-222-223-r{0}" -f $r)
        $exitCode = 0
        $roundLog = @()
        try {
            & (Join-Path $PSScriptRoot "stress-next-213.ps1") `
                -Iterations $Iterations -IntervalMs $IntervalMs -Package $Package `
                -OutPrefix $prefix -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY `
                -NativeGrowthLimitMb $NativeGrowthLimitMb -JavaHeapLimitMb $JavaHeapLimitMb `
                -NativePeakWarnMb $NativePeakWarnMb | Tee-Object -Variable roundLog
            if ($LASTEXITCODE -is [int]) { $exitCode = $LASTEXITCODE }
        } catch {
            $roundLog += "ERROR in round ${r}: $($_.Exception.Message)"
            Write-Output $roundLog[-1]
            $exitCode = 1
        }
        $results += [pscustomobject]@{
            Round = $r
            Prefix = $prefix
            ExitCode = $exitCode
            Console = ($roundLog -join "`n")
        }
        if ($exitCode -ne 0) {
            Write-Output "!! round $r failed its verdict - continuing with the next round anyway so"
            Write-Output "   the failure can be characterised (single occurrence vs every round)."
        }
        # The stress script cold-starts at the beginning of each run, which is the force-stop
        # the plan asks for between rounds. Nothing else to reset here.
    }
}
finally {
    Restore-Screen $screenT
}

Write-Output ""
Write-Output "=== L2 summary (plan §5.3: all rounds must PASS) ==="
# Read every round's verdict off disk rather than only the rounds this invocation ran, so a
# single-round re-run still reports the whole picture.
$allPass = $true
for ($r = 1; $r -le $lastRound; $r++) {
    $prefix = Join-Path $OutDir ("stress-213-222-223-r{0}" -f $r)
    $verdictPath = "$prefix-verdict.txt"
    $overall = "MISSING"
    if (Test-Path $verdictPath) {
        $overall = ((Get-Content $verdictPath | Select-String '^OVERALL:').Line) -replace '^OVERALL:\s*', ''
    }
    Write-Output ("round {0}: verdict={1}  ({2}-state.txt)" -f $r, $overall, $prefix)
    if ($overall -match '^FAIL' -or $overall -eq "MISSING") { $allPass = $false }
}
$summary = @()
$summary += "L2 OVERALL: $(if ($allPass) { 'PASS' } else { 'FAIL' })  (rounds=$lastRound x $Iterations @ ${IntervalMs}ms)"
$summary | ForEach-Object { Write-Output $_ }
$summary | Set-Content -Path (Join-Path $OutDir "l2-summary.txt")

exit $(if ($allPass) { 0 } else { 1 })
