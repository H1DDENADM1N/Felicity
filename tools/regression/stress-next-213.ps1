<#
.SYNOPSIS
    L2 - device long-run for the #213 OOM regression (PRs #222 sticky FFmpeg + #223 cover decode).

.DESCRIPTION
    Drives N sequential NEXT presses at slow cadence (the sequential-playback scenario that
    OOMed the upstream build after ~47 tracks) and judges the run against the hard criteria of
    the regression plan (§5.3):

        PID stable, 0 x OutOfMemoryError, 0 x FATAL EXCEPTION, DIAG restore == 0,
        native-heap growth bounded (the #223 half), no new app tombstone.

    Compared to the older dist/stress-next-213.ps1 this version:
      * cold-starts the app and opens the player screen per plan §5.1,
      * samples Native Heap / Java Heap / TOTAL PSS from `dumpsys meminfo` per iteration
        (§5.3 needs those, the old script only took TOTAL PSS),
      * takes a tombstone inventory before/after and pulls any new tombstone,
      * ends with a PASS/FAIL verdict table written next to the evidence.

    Two modes:
      live    (default)  runs the whole thing on the connected device
      -Analyze             re-judges existing state/logcat files (used by selftest.ps1 to
                           prove the judge still FAILs on the un-fixed baseline evidence)

.EXAMPLE
    pwsh -File tools/regression/stress-next-213.ps1 -Iterations 200 -IntervalMs 2500 `
         -OutPrefix dist/regression/l2/stress-213-222-223-r1

.EXAMPLE
    pwsh -File tools/regression/stress-next-213.ps1 -Analyze `
         -StateFile dist/ab-baseline-213-n80-state.txt -LogFile dist/ab-baseline-213-n80-logcat.txt
#>
param(
    [int]$Iterations = 200,
    [int]$IntervalMs = 2500,
    [int]$MemSampleEvery = 1,
    [string]$Package = "app.simple.felicity",
    [string]$OutPrefix = "dist/regression/l2/stress-213",
    [switch]$SkipColdStart,
    [int]$MiniPlayerX = 636,
    [int]$MiniPlayerY = 2674,

    [switch]$Analyze,
    [string]$StateFile = "",
    [string]$LogFile = "",
    [int]$TombstoneNewCount = 0,

    # Verdict thresholds. Defaults follow the plan §5.3 table; growth is judged on the
    # mean of the first vs the last 10 samples so a sawtooth does not read as monotonic.
    [int]$NativeGrowthLimitMb = 60,
    [int]$JavaHeapLimitMb = 350,
    [int]$NativePeakWarnMb = 196,
    [int]$MaxRestore = 0,
    [int]$MaxFallback = 1
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

# ---------------------------------------------------------------------------------------------
# The judge. Kept separate from collection so it can be replayed against historical evidence.
# ---------------------------------------------------------------------------------------------
function Invoke-StressAnalysis {
    param(
        [string]$StateFile,
        [string]$LogFile,
        [int]$TombstoneNewCount = 0,
        [int]$NativeGrowthLimitMb = 60,
        [int]$JavaHeapLimitMb = 350,
        [int]$NativePeakWarnMb = 196,
        [int]$MaxRestore = 0,
        [int]$MaxFallback = 1
    )

    $rows = @()
    foreach ($line in (Get-Content $StateFile -ErrorAction Stop)) {
        if ($line -match '^\s*(\d+):\s+(.+?)\s+item=(-?\d+)\s+->\s+(.+?)\s+item=(-?\d+)\s+(.*)$') {
            # Capture the outer groups FIRST: every `$rest -match` below overwrites $Matches.
            $idx = [int]$Matches[1]
            $itemBefore = [int]$Matches[3]
            $itemAfter = [int]$Matches[5]
            $rest = $Matches[6]
            $pssKb = -1; if ($rest -match 'pss_kb=(\d+)') { $pssKb = [int]$Matches[1] }
            elseif ($rest -match 'pss=(\d+)MB') { $pssKb = [int]$Matches[1] * 1024 }
            $natKb = -1; if ($rest -match 'native_kb=(\d+)') { $natKb = [int]$Matches[1] }
            $javKb = -1; if ($rest -match 'java_kb=(\d+)') { $javKb = [int]$Matches[1] }
            $rowPid = ""
            if ($rest -match 'pid=(\d+)') { $rowPid = $Matches[1] }
            $rows += [pscustomobject]@{
                Index = $idx
                ItemBefore = $itemBefore
                ItemAfter = $itemAfter
                PssKb = $pssKb
                NativeKb = $natKb
                JavaKb = $javKb
                Pid = $rowPid
            }
        }
    }

    $logText = ""
    if ($LogFile -and (Test-Path $LogFile)) { $logText = (Get-Content $LogFile -Raw -ErrorAction SilentlyContinue) }
    if ($null -eq $logText) { $logText = "" }
    $count = { param($needle) ([regex]::Matches($logText, [regex]::Escape($needle))).Count }

    $v = New-VerdictSet

    # --- process stability -------------------------------------------------------------------
    $pids = @($rows | Where-Object { $_.Pid } | Select-Object -ExpandProperty Pid -Unique)
    $aborted = (Get-Content $StateFile -Raw) -match 'ABORT at iteration'
    $pidStable = ($pids.Count -le 1) -and (-not $aborted)
    Add-Verdict $v "HARD" "PID stable" ($(if ($pidStable) { "PASS" } else { "FAIL" })) `
        ("distinct PIDs={0}, abort marker={1}" -f $pids.Count, $aborted)

    # --- queue actually advanced (report; L2 has no hard advance gate in the plan) ------------
    $advanced = 0; $wrapped = $false
    foreach ($r in $rows) {
        if ($r.ItemAfter -ne $r.ItemBefore) {
            $advanced++
            if ($r.ItemAfter -lt $r.ItemBefore) { $wrapped = $true }
        }
    }
    $advRatio = if ($rows.Count -gt 0) { $advanced / $rows.Count } else { 0 }
    Add-Verdict $v "SOFT" "track advance >= 50% of iterations" `
        ($(if ($advRatio -ge 0.5 -or $wrapped) { "PASS" } else { "WARN" })) `
        ("{0}/{1} iterations changed track{2}" -f $advanced, $rows.Count, ($(if ($wrapped) { ", queue wrapped" } else { "" })))

    # --- logcat signals -----------------------------------------------------------------------
    $oom = & $count "OutOfMemoryError"
    $fatal = & $count "FATAL EXCEPTION"
    $restore = & $count "DIAG restore"
    $fallback = & $count "DIAG fallback"
    $sticky = & $count "DIAG sticky"
    $bitmapAbort = & $count "cannot access an invalid/free'd bitmap"
    $playerInit = & $count "ExoPlayerImpl: Init"

    Add-Verdict $v "HARD" "OutOfMemoryError == 0" ($(if ($oom -eq 0) { "PASS" } else { "FAIL" })) "count=$oom"
    Add-Verdict $v "HARD" "FATAL EXCEPTION == 0" ($(if ($fatal -eq 0) { "PASS" } else { "FAIL" })) "count=$fatal"
    Add-Verdict $v "HARD" "DIAG restore <= $MaxRestore (no per-track rebuild)" `
        ($(if ($restore -le $MaxRestore) { "PASS" } else { "FAIL" })) "restore=$restore, fallback=$fallback, sticky=$sticky"
    Add-Verdict $v "HARD" "DIAG fallback <= $MaxFallback (at most the initial sticky rebuild)" `
        ($(if ($fallback -le $MaxFallback) { "PASS" } else { "FAIL" })) "fallback=$fallback, ExoPlayer Init=$playerInit"

    # --- heap series ---------------------------------------------------------------------------
    $hasNative = @($rows | Where-Object { $_.NativeKb -gt 0 }).Count -gt 0
    if ($hasNative) {
        $series = @($rows | Where-Object { $_.NativeKb -gt 0 } | Select-Object -ExpandProperty NativeKb)
        $head = ($series | Select-Object -First 10 | Measure-Object -Average).Average
        $tail = ($series | Select-Object -Last 10 | Measure-Object -Average).Average
        $peak = ($series | Measure-Object -Maximum).Maximum
        $growthMb = [math]::Round(($tail - $head) / 1024, 1)
        $peakMb = [math]::Round($peak / 1024, 1)
        Add-Verdict $v "HARD" "native heap growth <= ${NativeGrowthLimitMb} MB (#223 half)" `
            ($(if ($growthMb -le $NativeGrowthLimitMb) { "PASS" } else { "FAIL" })) `
            ("first10avg={0}MB last10avg={1}MB growth={2}MB peak={3}MB" -f `
                [math]::Round($head/1024,1), [math]::Round($tail/1024,1), $growthMb, $peakMb)
        Add-Verdict $v "SOFT" "native heap peak <= ${NativePeakWarnMb} MB (plan §5.3 number)" `
            ($(if ($peakMb -le $NativePeakWarnMb) { "PASS" } else { "WARN" })) "peak=${peakMb}MB"
    } else {
        Add-Verdict $v "SOFT" "native heap series" "SKIP" "no native_kb column in state file (legacy evidence)"
    }

    $hasJava = @($rows | Where-Object { $_.JavaKb -gt 0 }).Count -gt 0
    if ($hasJava) {
        $jseries = @($rows | Where-Object { $_.JavaKb -gt 0 } | Select-Object -ExpandProperty JavaKb)
        $jpeakMb = [math]::Round((($jseries | Measure-Object -Maximum).Maximum) / 1024, 1)
        $jtailMb = [math]::Round((($jseries | Select-Object -Last 10 | Measure-Object -Average).Average) / 1024, 1)
        Add-Verdict $v "HARD" "Java heap peak <= ${JavaHeapLimitMb} MB" `
            ($(if ($jpeakMb -le $JavaHeapLimitMb) { "PASS" } else { "FAIL" })) `
            ("peak=${jpeakMb}MB last10avg=${jtailMb}MB (fixed band is 40-90MB)")
    } else {
        Add-Verdict $v "SOFT" "Java heap series" "SKIP" "no java_kb column in state file (legacy evidence)"
    }

    $pssRows = @($rows | Where-Object { $_.PssKb -gt 0 })
    if ($pssRows.Count -ge 10) {
        $pseries = @($pssRows | Select-Object -ExpandProperty PssKb)
        $pHead = ($pseries | Select-Object -First 10 | Measure-Object -Average).Average
        $pTail = ($pseries | Select-Object -Last 10 | Measure-Object -Average).Average
        $pPeak = ($pseries | Measure-Object -Maximum).Maximum
        $pGrowthMb = [math]::Round(($pTail - $pHead) / 1024, 1)
        $pPeakMb = [math]::Round($pPeak / 1024, 1)
        Add-Verdict $v "SOFT" "TOTAL PSS sawtooth (no monotonic rise)" `
            ($(if ($pGrowthMb -le 150 -and $pPeakMb -le 600) { "PASS" } else { "WARN" })) `
            ("first10avg={0}MB last10avg={1}MB growth={2}MB peak={3}MB" -f `
                [math]::Round($pHead/1024,1), [math]::Round($pTail/1024,1), $pGrowthMb, $pPeakMb)
    }

    # --- tombstones ------------------------------------------------------------------------------
    if ($TombstoneNewCount -gt 0) {
        Add-Verdict $v "HARD" "no new tombstone" "FAIL" "new tombstones=$TombstoneNewCount"
    } else {
        Add-Verdict $v "HARD" "no new tombstone" "PASS" "delta=0"
    }

    Add-Verdict $v "SOFT" "free'd-bitmap abort (#223 race)" `
        ($(if ($bitmapAbort -eq 0) { "PASS" } else { "FAIL" })) "count=$bitmapAbort"

    $overall = Get-OverallVerdict $v
    return [pscustomobject]@{
        Overall = $overall
        Rows = $rows
        Verdicts = $v
        Counts = [pscustomobject]@{
            Oom = $oom; Fatal = $fatal; Restore = $restore; Fallback = $fallback
            Sticky = $sticky; BitmapAbort = $bitmapAbort; PlayerInit = $playerInit
            Advanced = $advanced; Wrapped = $wrapped
        }
    }
}

# ---------------------------------------------------------------------------------------------
# Analyze-only mode
# ---------------------------------------------------------------------------------------------
if ($Analyze) {
    if (-not $StateFile -or -not (Test-Path $StateFile)) { throw "-Analyze needs -StateFile" }
    $result = Invoke-StressAnalysis -StateFile $StateFile -LogFile $LogFile `
        -TombstoneNewCount $TombstoneNewCount `
        -NativeGrowthLimitMb $NativeGrowthLimitMb -JavaHeapLimitMb $JavaHeapLimitMb `
        -NativePeakWarnMb $NativePeakWarnMb -MaxRestore $MaxRestore -MaxFallback $MaxFallback
    Write-Output "=== stress-213 verdict ($StateFile) ==="
    Format-VerdictTable $result.Verdicts | ForEach-Object { Write-Output $_ }
    exit $(if ($result.Overall -eq "FAIL") { 1 } else { 0 })
}

# ---------------------------------------------------------------------------------------------
# Live run
# ---------------------------------------------------------------------------------------------
Test-AdbDevice | Out-Null

$stateFile = "$OutPrefix-state.txt"
$logFile = "$OutPrefix-logcat.txt"
$verdictFile = "$OutPrefix-verdict.txt"
$dir = Split-Path -Parent $OutPrefix
if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }

$screenT = Set-ScreenAwake
$failStage = ""
# Initialised up front: a cold-start failure throws out of the try block, and the evidence
# section below still runs so the round reports FAIL with a reason instead of crashing.
$procId0 = $null
$logProc = $null
$aborted = $false
$elapsed = 0
$anrBeforeCount = 0
$tombBefore = @()
try {
    # --- preflight / cold start ------------------------------------------------------------------
    Write-Output "=== preflight ==="
    $root = (adb shell id 2>&1 | Out-String)
    if ($root -notmatch 'uid=0') { Write-Output "NOTE: adb is not root; tombstone inventory may be incomplete." }

    if ($SkipColdStart) {
        $procId0 = Get-AppPid -Package $Package
        if (-not $procId0) { throw "$Package is not running; cold start required." }
        $snap0 = Get-SessionSnapshot -Package $Package
        if ($null -eq $snap0 -or $snap0.State -ne "PLAYING") {
            adb shell input keyevent 85 | Out-Null
            if (-not (Wait-SessionState -Package $Package -WantedState "PLAYING" -TimeoutSec 20)) {
                throw "Playback did not start."
            }
        }
    } else {
        Write-Output "Cold start (force-stop -> launch -> open player -> PLAY)..."
        $procId0 = Invoke-ColdStart -Package $Package -OpenPlayer `
            -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY
    }

    $mem0 = Get-MemSampleKB $procId0
    # am_anr baseline: logcat -c does not clear the events buffer, so the run's own ANRs must
    # be counted as a delta against this snapshot.
    $anrTextBefore = Get-AnrEventText -Package $Package
    $anrBeforeCount = ([regex]::Matches($anrTextBefore, "am_anr.*?" + [regex]::Escape($Package))).Count
    $tombBefore = Get-TombstoneInventory
    $tombBefore | ForEach-Object { "$($_.Mtime) $($_.Name)" } | Set-Content -Path "$OutPrefix-tombstones-before.txt"

    Write-Output ("PID at start  : {0}" -f $procId0)
    Write-Output ("Iterations    : {0}" -f $Iterations)
    Write-Output ("Interval (ms) : {0}" -f $IntervalMs)
    Write-Output ("Start mem (MB): PSS {0}, Native {1}, Java {2}" -f `
        [math]::Round($mem0.PssKb/1024), [math]::Round($mem0.NativeKb/1024), [math]::Round($mem0.JavaKb/1024))
    Write-Output ("Tombstones    : {0} existing" -f @($tombBefore).Count)

    # --- capture + loop --------------------------------------------------------------------------
    $logProc = Start-LogcatCapture -LogFile $logFile
    Write-Output "Logcat capture started (host PID $($logProc.Id))"

    "start=$(Get-Date) iterations=$Iterations intervalMs=$IntervalMs pid0=$procId0 pss0kb=$($mem0.PssKb) native0kb=$($mem0.NativeKb) java0kb=$($mem0.JavaKb)" |
        Set-Content -Path $stateFile

    $start = Get-Date
    $aborted = $false
    for ($i = 1; $i -le $Iterations; $i++) {
        $before = Get-SessionSnapshot -Package $Package
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Milliseconds $IntervalMs
        $after = Get-SessionSnapshot -Package $Package

        $curPid = Get-AppPid -Package $Package
        $mem = if ($i % $MemSampleEvery -eq 0) { Get-MemSampleKB $curPid } else { Get-MemSampleKB $null }
        $line = ("{0,3}: {1} item={2} -> {3} item={4}  pss_kb={5} native_kb={6} java_kb={7} pid={8}" -f `
            $i,
            ($(if ($null -ne $before) { $before.State } else { "?" })),
            ($(if ($null -ne $before -and $null -ne $before.Item) { $before.Item } else { "-" })),
            ($(if ($null -ne $after) { $after.State } else { "?" })),
            ($(if ($null -ne $after -and $null -ne $after.Item) { $after.Item } else { "-" })),
            $mem.PssKb, $mem.NativeKb, $mem.JavaKb, $curPid)
        Add-Content -Path $stateFile -Value $line

        if (-not $curPid -or $curPid -ne $procId0) {
            $note = "ABORT at iteration $i`: process changed ($procId0 -> '$curPid')"
            Add-Content -Path $stateFile -Value $note
            Write-Output $note
            $aborted = $true
            break
        }
        if ($i % 10 -eq 0) {
            Write-Output ("{0,3}: PSS {1}MB Native {2}MB Java {3}MB pid {4}" -f $i, `
                [math]::Round($mem.PssKb/1024), [math]::Round($mem.NativeKb/1024), `
                [math]::Round($mem.JavaKb/1024), $curPid)
        }
    }
    $elapsed = [math]::Round(((Get-Date) - $start).TotalSeconds)
    Write-Output "=== loop done in ${elapsed}s ==="
}
catch {
    $failStage = $_.Exception.Message
    Write-Output "ERROR: $failStage"
}
finally {
    if ($logProc) { Stop-LogcatCapture $logProc }
    Restore-Screen $screenT
}

if (-not $aborted -and $failStage -eq "" -and $procId0) {
    $finalMem = Get-MemSampleKB $procId0
    "finalPssKb=$($finalMem.PssKb) finalNativeKb=$($finalMem.NativeKb) finalJavaKb=$($finalMem.JavaKb) finalPid=$procId0 elapsed=${elapsed}s" |
        Add-Content -Path $stateFile
}

# A cold-start failure can throw before the loop ever writes the state file. Give the judge
# something to read so the round reports FAIL (with the reason) instead of crashing.
if (-not (Test-Path $stateFile)) {
    "start=$(Get-Date) iterations=$Iterations intervalMs=$IntervalMs failStage=$failStage" |
        Set-Content -Path $stateFile
}

# --- tombstones after ---------------------------------------------------------------------------
$tombAfter = Get-TombstoneInventory
$tombAfter | ForEach-Object { "$($_.Mtime) $($_.Name)" } | Set-Content -Path "$OutPrefix-tombstones-after.txt"
$newTombs = @(Get-NewTombstones -Before $tombBefore -After $tombAfter)
$pulledRelevant = 0
$tombDir = Split-Path -Parent $OutPrefix
foreach ($t in $newTombs) {
    $local = Join-Path $tombDir $t.Name
    adb pull "/data/tombstones/$($t.Name)" $local 2>$null | Out-Null
    if (Test-TombstoneRelevant -LocalPath $local -Package $Package) { $pulledRelevant++ }
    Write-Output ("new tombstone: {0} ({1} KB)" -f $t.Name, $t.SizeKb)
}

# --- am_anr events (the run should not raise any) --------------------------------------------------
Get-AnrEventText -Package $Package | Set-Content -Path "$OutPrefix-am_anr-events.txt"
$anrNow = Get-AmAnrCount -Package $Package
$anrDelta = $anrNow - $anrBeforeCount

# --- verdict ----------------------------------------------------------------------------------------
$result = Invoke-StressAnalysis -StateFile $stateFile -LogFile $logFile `
    -TombstoneNewCount $pulledRelevant `
    -NativeGrowthLimitMb $NativeGrowthLimitMb -JavaHeapLimitMb $JavaHeapLimitMb `
    -NativePeakWarnMb $NativePeakWarnMb -MaxRestore $MaxRestore -MaxFallback $MaxFallback

if ($failStage -ne "") {
    Add-Verdict $result.Verdicts "HARD" "run completed without harness error" "FAIL" $failStage
}
if ($anrDelta -gt 0) {
    Add-Verdict $result.Verdicts "SOFT" "am_anr events during run" "WARN" "delta=$anrDelta (L2 is not the ANR layer; see L3)"
}

Write-Output ""
Write-Output "=== log tally ==="
foreach ($kw in @("Primary decoder failed", "DIAG fallback", "DIAG restore", "DIAG sticky",
                  "OutOfMemoryError", "FATAL EXCEPTION", "ExoPlayerImpl: Init", "ExoPlayerImpl: Release")) {
    $n = ([regex]::Matches((Get-Content $logFile -Raw -ErrorAction SilentlyContinue), [regex]::Escape($kw))).Count
    Write-Output ("{0,-28} {1}" -f $kw, $n)
}

Write-Output ""
Write-Output "=== verdict (L2 #213: #222 + #223) ==="
$table = Format-VerdictTable $result.Verdicts
$table | ForEach-Object { Write-Output $_ }
$table | Set-Content -Path $verdictFile

Write-Output ""
Write-Output "evidence: $stateFile / $logFile / $verdictFile"
exit $(if ($result.Overall -eq "FAIL") { 1 } else { 0 })
