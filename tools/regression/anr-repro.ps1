<#
.SYNOPSIS
    Reproduce the issue #224 ANR and measure it honestly: presses sent, tracks actually
    reached, memory, and ANR events.

.DESCRIPTION
    Second version. The changes all came out of the investigation itself:

      * Tracks reached are measured, never assumed. A press is not a track change: with
        crossfade enabled the request pre-rolls the idle player and the next press throws it
        away, so a burst of presses can move the queue once. Measured on a OnePlus PLR110:
        12 presses at 900 ms advanced the queue by ONE item. A run that reports 300 presses
        and one track did almost no work, and its ANR count says nothing about per-track cost.
      * The run is timed, so the achieved cadence is reported next to the requested interval.
        `adb shell input keyevent` costs ~60 ms by itself; if the achieved cadence ends up
        above the app's 600 ms rapid-skip window, the run exercised the crossfade path instead
        of the rapid-skip path, and says so.
      * In-loop sampling is OFF by default on purpose: every `dumpsys` round trip (~300-600 ms)
        inflates the cadence and perturbs exactly what is being measured. Memory and the media
        session's item id are read at the start and at the end; -SampleEvery re-enables a
        series when you want one.
      * The logcat buffers are dumped by this script immediately after the loop. The main ring
        buffer on the test device is 256 KiB and the ANR storm wraps it within a couple of
        minutes, so anything read by hand afterwards is gone.
      * It ends with a verdict against the acceptance thresholds from the issue: ANR = 0 and
        VmHWM <= 800 MB, gated on "did the buttons actually do anything".

.PARAMETER IntervalMs
    Sleep between presses. `adb shell input keyevent` itself costs ~60 ms, so the achieved
    cadence is higher; the script reports it.

.PARAMETER SampleEvery
    0 (default) = sample only at the start and end. Any positive number reads RSS and the
    session item id every N presses for a time series; expect that to slow the run down.

.PARAMETER DiagTag
    Logcat tag used by the app's counter (debug builds log
    "DIAG-224: transition=<id> artRequests=<n>"). Pass an empty string to disable.

.EXAMPLE
    pwsh -File anr-repro.ps1 -Iterations 300 -IntervalMs 200 -OutPrefix dist/anr-200ms

.EXAMPLE
    pwsh -File anr-repro.ps1 -Iterations 45 -IntervalMs 800 -OutPrefix dist/anr-800ms
#>
param(
    [int]$Iterations = 60,
    [int]$IntervalMs = 200,
    [string]$Package = "app.simple.felicity",
    [string]$OutPrefix = "dist/anr-run",
    [int]$SampleEvery = 0,
    [string]$DiagTag = "DIAG-224",
    [int]$MemoryLimitMb = 800,
    [switch]$SkipPreflight
)

$ErrorActionPreference = "Stop"

# All output goes through Write-Output, never Write-Host: run-l3-anr.ps1 captures this
# script with `| Out-String` and parses the verdict out of it, and Write-Host writes to the
# information stream, which Out-String does not collect (that made every L3 round unreadable).

function Invoke-Adb([string]$adbArgs) {
    return (adb shell $adbArgs 2>&1 | Out-String).Trim()
}

function Get-Pid {
    return (adb shell "pidof $Package" 2>&1 | Out-String).Trim()
}

function Get-Memory([string]$procId) {
    $raw = adb shell "cat /proc/$procId/status 2>/dev/null" 2>&1 | Out-String
    $rss = [regex]::Match($raw, "VmRSS:\s+(\d+)").Groups[1].Value
    $hwm = [regex]::Match($raw, "VmHWM:\s+(\d+)").Groups[1].Value
    return [pscustomobject]@{ Rss = [int]$rss; Hwm = [int]$hwm }
}

# State and active item id of the app's media session. Used as a liveness signal and for the
# end-to-end "did the queue move" delta, never as a per-press counter.
function Get-SessionSnapshot {
    $dump = (adb shell dumpsys media_session 2>&1 | Out-String)
    $anchor = $dump.IndexOf("Media button session is $Package")
    if ($anchor -lt 0) {
        $anchor = $dump.IndexOf("package=$Package")
    }
    if ($anchor -lt 0) { return $null }

    $tail = $dump.Substring($anchor)
    $state = [regex]::Match($tail, 'state=PlaybackState \{state=([A-Z_]+)')
    $item = [regex]::Match($tail, 'active item id=(-?\d+)')
    return [pscustomobject]@{
        State = if ($state.Success) { $state.Groups[1].Value } else { "?" }
        Item  = if ($item.Success) { [int]$item.Groups[1].Value } else { $null }
    }
}

function Get-AnrCount([string]$procId) {
    $raw = adb shell "logcat -b events -d -s am_anr" 2>&1 | Out-String
    return ([regex]::Matches($raw, "am_anr.*?,\s*$procId,")).Count
}

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    throw "adb not found on PATH"
}

$procId = Get-Pid
if (-not $procId) { throw "$Package is not running - start it, open the player screen, start playback." }

$mem0 = Get-Memory $procId
$session0 = Get-SessionSnapshot

if (-not $SkipPreflight) {
    $resumed = Invoke-Adb "dumpsys activity activities" | Select-String "topResumedActivity" | Out-String
    if ($resumed -notmatch [regex]::Escape($Package)) {
        Write-Output "==> WARNING: $Package is not the resumed activity."
        Write-Output "    Media keys are only forwarded to the focused app; this run will measure nothing."
        Write-Output "    $resumed"
    }
    if ($null -eq $session0) {
        Write-Output "==> WARNING: could not find a media session for $Package."
        Write-Output "    Press PLAY first; without a session the keys are dropped or go elsewhere."
    } elseif ($session0.State -ne "PLAYING") {
        Write-Output "==> WARNING: session state is $($session0.State), not PLAYING."
    }
}

Write-Output "=== preflight ==="
Write-Output "Package        : $Package"
Write-Output "PID at start   : $procId"
Write-Output "Iterations     : $Iterations presses"
Write-Output "Interval (ms)  : $IntervalMs (+ ~60 ms of adb per press)"
Write-Output "RSS at start   : $([int]($mem0.Rss / 1024)) MB (HWM $([int]($mem0.Hwm / 1024)) MB)"
Write-Output "Session        : $(if ($null -ne $session0) { "$($session0.State), item $($session0.Item)" } else { 'not found' })"
Write-Output "State output   : $OutPrefix-state.txt"
Write-Output "Diag output    : $OutPrefix-diag.txt"

Set-Content -Path "$OutPrefix-state.txt" -Value "press rss_kb hwm_kb pid item"

adb logcat -c | Out-Null

$startHwm = $mem0.Hwm
$startTime = Get-Date

for ($i = 1; $i -le $Iterations; $i++) {
    adb shell input keyevent 87 | Out-Null
    Start-Sleep -Milliseconds $IntervalMs

    if (($SampleEvery -gt 0) -and ($i % $SampleEvery -eq 0)) {
        $samplePid = Get-Pid
        if ($samplePid) {
            $mem = Get-Memory $samplePid
            $snap = Get-SessionSnapshot
            $itemText = if ($null -ne $snap -and $null -ne $snap.Item) { $snap.Item } else { "-" }
            Add-Content -Path "$OutPrefix-state.txt" -Value "$i $($mem.Rss) $($mem.Hwm) $samplePid $itemText"
            Write-Output ("{0,4}: rss={1,5} MB  hwm={2,5} MB  pid={3}  item={4}" -f `
                $i, [int]($mem.Rss / 1024), [int]($mem.Hwm / 1024), $samplePid, $itemText)
        }
    }
}

$elapsed = ((Get-Date) - $startTime).TotalSeconds

$procIdEnd = Get-Pid
$anr = if ($procIdEnd) { Get-AnrCount $procIdEnd } else { 0 }
$memEnd = if ($procIdEnd) { Get-Memory $procIdEnd } else { $null }
$sessionEnd = if ($procIdEnd) { Get-SessionSnapshot } else { $null }

# Dump the buffers here, while they still hold this run.
if ($DiagTag) {
    adb logcat -d -s $DiagTag > "$OutPrefix-diag.txt" 2>&1
}
# An empty logcat result makes Get-Content -Raw return $null, which would blow up the regex
# calls below. Release builds log no DIAG lines at all, so this is the normal case there.
$diagText = ""
if ($DiagTag -and (Test-Path "$OutPrefix-diag.txt")) {
    $rawDiag = Get-Content "$OutPrefix-diag.txt" -Raw
    if ($null -ne $rawDiag) { $diagText = [string]$rawDiag }
}

$uiTransitions = ([regex]::Matches($diagText, "transition=\d+")).Count
$artRequests = @([regex]::Matches($diagText, "artRequests=(\d+)") | ForEach-Object { [int]$_.Groups[1].Value })

$cadence = if ($elapsed -gt 0) { [math]::Round($elapsed * 1000 / $Iterations) } else { 0 }
$hwmMb = if ($memEnd) { [int]($memEnd.Hwm / 1024) } else { 0 }
$rssMb = if ($memEnd) { [int]($memEnd.Rss / 1024) } else { 0 }
$hwmGrowth = if ($memEnd) { [math]::Round(($memEnd.Hwm - $startHwm) / 1024) } else { 0 }
$rssGrowth = if ($memEnd) { [math]::Round(($memEnd.Rss - $mem0.Rss) / 1024) } else { 0 }
# RSS, not VmHWM: a peak is monotonic, so on a process that already peaked the HWM delta reads
# 0 and hides the per-press cost completely.
$costPerPress = if ($memEnd -and $Iterations -gt 0) { [math]::Round($rssGrowth / $Iterations, 1) } else { 0 }

$reach = $null
$reachWrapped = $false
if ($null -ne $session0 -and $null -ne $sessionEnd -and $null -ne $session0.Item -and $null -ne $sessionEnd.Item) {
    $reach = $sessionEnd.Item - $session0.Item
    if ($reach -lt 0) {
        # The queue wrapped. Its length is not exposed here (1564 on the test device), so do
        # not guess 1000: that produced a bogus "-264 of 300 presses" verdict in an earlier run.
        $reach = $null
        $reachWrapped = $true
    }
}

Write-Output ""
Write-Output "=== result ==="
Write-Output "Elapsed        : $([math]::Round($elapsed)) s  (achieved cadence $cadence ms/press)"
Write-Output "PID at end     : $procIdEnd (started with $procId)"
if ($memEnd) {
    Write-Output "RSS at end     : $rssMb MB (HWM $hwmMb MB)"
    if ($rssGrowth -ge 0) {
        Write-Output "Growth         : RSS +$rssGrowth MB, HWM +$hwmGrowth MB  ($costPerPress MB/press)"
    } else {
        Write-Output "Growth         : RSS $rssGrowth MB, HWM +$hwmGrowth MB  (GC reclaimed more than the run allocated)"
    }
}
Write-Output "ANR dialogs    : $anr"
Write-Output ""

Write-Output "=== did the buttons do anything ==="
Write-Output "Presses sent        : $Iterations"
if ($null -ne $reach) {
    Write-Output ("Track advance       : +{0} item(s), item {1} -> {2}" -f $reach, $session0.Item, $sessionEnd.Item)
} elseif ($reachWrapped) {
    Write-Output ("Track advance       : wrapped the queue (item {0} -> {1}); exact count unknown" -f $session0.Item, $sessionEnd.Item)
} else {
    Write-Output "Track advance       : unknown (media session not readable)"
}
if ($uiTransitions -gt 0) {
    Write-Output "UI transitions      : $uiTransitions (from $DiagTag; a burst collapses into one wake-up)"
}
if ($artRequests.Count -gt 0) {
    $sum = ($artRequests | Measure-Object -Sum).Sum
    $max = ($artRequests | Measure-Object -Maximum).Maximum
    Write-Output ("Art requests        : {0} total across those UI transitions, max {1} in one" -f $sum, $max)
}
Write-Output ""

$advanced = if ($null -ne $reach) { $reach } else { $uiTransitions }
# Wrapping proves the queue moved even though we cannot count how far.
$meaningful = $reachWrapped -or ($advanced -ge ($Iterations / 2))

if (-not $meaningful) {
    Write-Output "!! Only $advanced of $Iterations presses advanced the queue."
    Write-Output "   This run mostly measured press handling, not per-track cost: with crossfade on, a"
    Write-Output "   burst of skips is pre-rolled and thrown away (see issue #224). Compare builds only"
    Write-Output "   when their track advance is similar."
    Write-Output ""
}
if ($cadence -gt 600) {
    Write-Output "!! Achieved cadence ($cadence ms/press) is above the 600 ms rapid-skip window."
    Write-Output "   Presses were therefore spaced like deliberate skips, not like a burst. Usual causes:"
    Write-Output "   adb round-trip cost on this host, -SampleEvery, or the device being wedged by an ANR"
    Write-Output "   dialog (input dispatch slows down exactly when the run gets interesting)."
    Write-Output ""
}

Write-Output "=== acceptance (#224) ==="
$anrOk = $anr -eq 0
$hwmOk = $memEnd -and ($hwmMb -le $MemoryLimitMb)
Write-Output ("ANR = 0              : {0} ({1})" -f ($(if ($anrOk) { "PASS" } else { "FAIL" })), $anr)
Write-Output ("VmHWM <= {0} MB      : {1} ({2} MB)" -f `
    $MemoryLimitMb, ($(if ($hwmOk) { "PASS" } else { "FAIL" })), $hwmMb)
Write-Output ("Same PID throughout  : {0}" -f ($(if ($procIdEnd -eq $procId) { "PASS" } else { "FAIL" })))
if (-not $meaningful) {
    Write-Output "Track advance gate   : FAIL - the run is not a valid comparison (see above)"
}
Write-Output ""

if ($anr -gt 0) {
    Write-Output "Traces:     pwsh -File anr-collect.ps1 -ProcessId $procIdEnd -OutDir $OutPrefix-traces"
    Write-Output "Summarise:  python anr-summarize.py $OutPrefix-traces"
}
