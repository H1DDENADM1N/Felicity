<#
.SYNOPSIS
    L4 - behaviour acceptance checklist (plan §7): "fixing A must not break B".

.DESCRIPTION
    The #225 fixes all short-circuit the rapid-skip path, so the plan requires confirming the
    original semantics on *slow* and *automatic* transitions. Some of that needs ears and eyes
    (an audible crossfade), some is automatable. This script drives what adb can drive, captures
    the evidence (screenshots, logcat windows, DIAG-224 counters) and asks a human to confirm
    each item. Results land in <OutDir>/l4-results.md.

    Items and what the harness does:

      #1  slow NEXT (3x, 1.5s apart)     - sends the keys, human confirms audible crossfade
      #2  automatic transition           - taps the seekbar near the end, waits for the natural
                                           transition, human confirms the crossfade
      #3  cover after a skip burst       - 10 NEXT @200ms, screenshots at +1s/+3s, human confirms
                                           the stopped track shows its own cover
      #4  waveform after a skip burst    - same run as #3, human confirms the waveform renders
      #5  first player open              - cold start, screenshot right after opening, human
                                           confirms the cover is immediate (no 300ms wait)
      #6  accent / theme colour change   - guided: human switches the accent, before/after shots
      #7  explicit decoder change        - guided: human switches the decoder in settings, harness
                                           waits for the pref-change log line and verifies the
                                           engine follows the new preference (no stale segment)
      #8  queue replaced                 - guided: human starts a different album, harness counts
                                           DIAG restore (exactly one after a sticky segment)
      #9  Hi-Res / output sink change    - guided: human toggles, harness verifies the decoder
                                           stays sticky-FFmpeg (keepStickyFallback)
      #10 notification shade during burst- 20 NEXT @200ms with the shade expanded, then asserts
                                           no ANR and a stable PID (keys ignored there is OK)
      #11 diacritic search               - guided: human types the plain ASCII form of an
                                           accented title/artist in Library -> Search,
                                           before/after screenshots, human confirms the match

    Run on the debug build when possible: items #3/#4/#10 then also get DIAG-224 counters.

.EXAMPLE
    pwsh -File tools/regression/l4-behavior.ps1 -OutDir dist/regression/l4
#>
param(
    [string]$Package = "app.simple.felicity",
    [string]$OutDir = "dist/regression/l4",
    [int]$MiniPlayerX = 636,
    [int]$MiniPlayerY = 2674,
    [switch]$SkipInteractive   # drive everything that does not need a human; mark the rest SKIPPED
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

Test-AdbDevice | Out-Null
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }

$results = New-Object System.Collections.Generic.List[object]
$evidenceIdx = 0

function Record-L4 {
    param([string]$Item, [string]$Name, [string]$Verdict, [string]$Evidence = "", [string]$Note = "")
    $results.Add([pscustomobject]@{ Item = $Item; Name = $Name; Verdict = $Verdict; Evidence = $Evidence; Note = $Note })
}

function Get-EvidenceFile {
    param([string]$Suffix)
    $script:evidenceIdx++
    return (Join-Path $OutDir ("l4-{0:00}-{1}.txt" -f $script:evidenceIdx, $Suffix))
}

function Confirm-WithHuman {
    param([string]$Question)
    if ($SkipInteractive) { return "SKIPPED" }
    while ($true) {
        $answer = Read-Host "$Question [y=pass / n=fail / s=skip]"
        switch ($answer.ToLower()) {
            "y" { return "PASS" }
            "n" { return "FAIL" }
            "s" { return "SKIPPED" }
            default { Write-Output "  answer y / n / s" }
        }
    }
}

function New-LogcatWindow {
    # Capture logcat for a bounded window while the human (or the burst) acts.
    param([string]$Suffix, [int]$Seconds = 15)
    $file = Get-EvidenceFile $Suffix
    $p = Start-LogcatCapture -LogFile $file
    return [pscustomobject]@{ File = $file; Process = $p; Seconds = $Seconds }
}

$screenT = Set-ScreenAwake
try {
    # ------------------------------------------------------------------ #1 slow NEXT
    Write-Output ""
    Write-Output "=== #1 single slow NEXT keeps crossfade ==="
    Invoke-ColdStart -Package $Package -OpenPlayer -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY | Out-Null
    $cap = New-LogcatWindow "slow-next-logcat" 20
    for ($i = 1; $i -le 3; $i++) {
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Milliseconds 1500
    }
    Start-Sleep -Seconds 8
    Stop-LogcatCapture $cap.Process
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-01-slow-next.png")
    $v1 = Confirm-WithHuman "Did each of the 3 slow skips fade (audible crossfade)?"
    Record-L4 "#1" "slow NEXT -> crossfade" $v1 $cap.File "screenshot l4-01-slow-next.png"

    # ------------------------------------------------------------------ #2 automatic transition
    Write-Output ""
    Write-Output "=== #2 automatic (end of track) transition keeps crossfade ==="
    Write-Output "Tapping the seekbar near the end (~92%) and waiting for the natural transition..."
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-02-before-seek.png")
    adb shell input tap 1150 2050 | Out-Null
    $cap2 = New-LogcatWindow "auto-transition-logcat" 30
    $before = Get-SessionSnapshot -Package $Package
    $moved = $false
    for ($i = 0; $i -lt 45; $i++) {
        Start-Sleep -Seconds 2
        $now = Get-SessionSnapshot -Package $Package
        if ($null -ne $now -and $null -ne $before -and $now.Item -ne $before.Item) { $moved = $true; break }
    }
    Stop-LogcatCapture $cap2.Process
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-02-after-auto.png")
    $autoNote = if ($moved) { "queue advanced without a keypress (item $($before.Item) -> $($now.Item))" } else { "queue did not move - finish this item manually" }
    $v2 = Confirm-WithHuman "Did the automatic transition fade (audible crossfade)?"
    Record-L4 "#2" "automatic transition -> crossfade" $v2 $cap2.File $autoNote

    # ------------------------------------------------------------------ #3/#4 skip burst end state
    Write-Output ""
    Write-Output "=== #3/#4 after a skip burst the stopped track shows cover + waveform ==="
    Invoke-ColdStart -Package $Package -OpenPlayer -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY | Out-Null
    $cap34 = New-LogcatWindow "burst-logcat" 45
    $burstBefore = Get-SessionSnapshot -Package $Package
    for ($i = 1; $i -le 10; $i++) {
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Milliseconds 200
    }
    Start-Sleep -Seconds 1
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-0304-burst-plus1s.png")
    Start-Sleep -Seconds 3
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-0304-burst-plus4s.png")
    $burstAfter = Get-SessionSnapshot -Package $Package
    Start-Sleep -Seconds 4
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-0304-burst-plus8s.png")
    Stop-LogcatCapture $cap34.Process
    $burstNote = "item $($burstBefore.Item) -> $($burstAfter.Item) after 10 presses"
    $v3 = Confirm-WithHuman "Does the stopped track show its own cover (not a stale/neighbour one)?"
    $v4 = Confirm-WithHuman "Does the waveform render for the stopped track (within ~2s of settling)?"
    Record-L4 "#3" "burst -> correct cover" $v3 $cap34.File $burstNote
    Record-L4 "#4" "burst -> waveform decoded" $v4 $cap34.File $burstNote

    # ------------------------------------------------------------------ #5 first open
    Write-Output ""
    Write-Output "=== #5 cover is immediate on first player open ==="
    adb shell am force-stop $Package
    Start-Sleep -Seconds 2
    adb shell am start -n "$Package/.activities.MainActivity" | Out-Null
    Wait-TopResumed -Package $Package -TimeoutSec 20 | Out-Null
    Start-Sleep -Seconds 2
    Open-PlayerScreen -Package $Package -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY
    Start-Sleep -Milliseconds 700
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-05-first-open.png")
    $v5 = Confirm-WithHuman "Was the cover already visible in the shot taken 0.7s after opening?"
    Record-L4 "#5" "first open -> immediate cover" $v5 (Join-Path $OutDir "l4-05-first-open.png")

    # ------------------------------------------------------------------ #6 accent change
    Write-Output ""
    Write-Output "=== #6 accent / theme colour animation ==="
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-06-before-accent.png")
    Write-Output "Please switch the accent colour in Settings (Theme -> accent), return to the player."
    $v6 = Confirm-WithHuman "Press Enter when done - did colours animate smoothly with no stale colour left?"
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-06-after-accent.png")
    Record-L4 "#6" "accent switch animates" $v6 "l4-06-before/after-accent.png"

    # ------------------------------------------------------------------ #7 explicit decoder change
    Write-Output ""
    Write-Output "=== #7 explicit decoder change after a sticky segment ==="
    Write-Output "Playing 3 slow NEXT first so the sticky FFmpeg segment is active..."
    $log7File = Get-EvidenceFile "decoder-switch-logcat"
    $cap7 = Start-LogcatCapture -LogFile $log7File
    for ($i = 1; $i -le 3; $i++) {
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Seconds 2
    }
    Write-Output "Please switch the audio decoder in Settings (Audio -> decoder) now."
    $ack7 = Confirm-WithHuman "Press Enter after switching - did the engine rebuild with the new decoder and play on?"
    Start-Sleep -Seconds 5
    for ($i = 1; $i -le 2; $i++) {   # keep playing: the old segment must not come back
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Seconds 2
    }
    Stop-LogcatCapture $cap7
    $log7 = Get-Content $log7File -Raw -ErrorAction SilentlyContinue
    if ($null -eq $log7) { $log7 = "" }
    $switchSeen = $log7 -match 'Audio decoder preference changed|Decoder preference'
    $restoreSeen = ([regex]::Matches($log7, 'DIAG restore')).Count
    $fallbackSeen = ([regex]::Matches($log7, 'DIAG fallback')).Count
    $auto7 = "decoderChange log={0}, DIAG fallback={1} (expected >=1), DIAG restore={2} (expected 0)" -f $switchSeen, $fallbackSeen, $restoreSeen
    $verdict7 = if ($ack7 -eq "FAIL") { "FAIL" }
        elseif ($ack7 -eq "SKIPPED") { "SKIPPED" }
        elseif (-not $switchSeen -or $restoreSeen -gt 0) { "FAIL" }
        else { "PASS" }
    Record-L4 "#7" "explicit decoder change rebuilds once, old segment gone" $verdict7 $log7File $auto7

    # ------------------------------------------------------------------ #8 queue replaced
    Write-Output ""
    Write-Output "=== #8 queue replaced -> exactly one restore, then sticky continues ==="
    $log8File = Get-EvidenceFile "queue-replace-logcat"
    $cap8 = Start-LogcatCapture -LogFile $log8File
    Write-Output "Please start playback of a DIFFERENT album/playlist (this replaces the queue) now."
    $v8 = Confirm-WithHuman "Press Enter after the new album started playing."
    Start-Sleep -Seconds 6
    adb shell input keyevent 87 | Out-Null
    Start-Sleep -Seconds 3
    Stop-LogcatCapture $cap8
    $log8 = Get-Content $log8File -Raw -ErrorAction SilentlyContinue
    if ($null -eq $log8) { $log8 = "" }
    $restores = ([regex]::Matches($log8, 'DIAG restore')).Count
    $auto8 = "DIAG restore count=$restores (expected exactly 1 after a sticky segment)"
    $verdict8 = if ($v8 -eq "FAIL") { "FAIL" }
        elseif ($SkipInteractive) { "SKIPPED" }
        elseif ($restores -eq 1) { $v8 } else { "FAIL" }
    Record-L4 "#8" "queue replace -> one restore" $verdict8 $log8File $auto8

    # ------------------------------------------------------------------ #9 unrelated rebuilds stay sticky
    Write-Output ""
    Write-Output "=== #9 Hi-Res / output sink change keeps FFmpeg sticky ==="
    Write-Output "Build a sticky segment first (2 slow NEXT), then toggle Hi-Res output in Settings."
    adb shell input keyevent 87 | Out-Null; Start-Sleep -Seconds 2
    adb shell input keyevent 87 | Out-Null; Start-Sleep -Seconds 2
    $log9File = Get-EvidenceFile "hires-toggle-logcat"
    $cap9 = Start-LogcatCapture -LogFile $log9File
    $v9 = Confirm-WithHuman "Press Enter after toggling Hi-Res output (and/or the output sink)."
    Start-Sleep -Seconds 6
    adb shell input keyevent 87 | Out-Null
    Start-Sleep -Seconds 3
    Stop-LogcatCapture $cap9
    $log9 = Get-Content $log9File -Raw -ErrorAction SilentlyContinue
    if ($null -eq $log9) { $log9 = "" }
    $ffmpegAfter = $log9 -match 'via Felicity Native FFmpeg Decoder'
    $restore9 = ([regex]::Matches($log9, 'DIAG restore')).Count
    $verdict9 = if ($v9 -eq "FAIL") { "FAIL" }
        elseif ($SkipInteractive) { "SKIPPED" }
        elseif ($restore9 -eq 0 -and $ffmpegAfter) { "PASS" } else { "FAIL" }
    Record-L4 "#9" "unrelated rebuild keeps sticky FFmpeg" $verdict9 $log9File "DIAG restore=$restore9, FFmpeg snapshot seen=$ffmpegAfter"

    # ------------------------------------------------------------------ #10 shade during burst
    Write-Output ""
    Write-Output "=== #10 notification shade during a burst -> no ANR ==="
    Invoke-ColdStart -Package $Package -OpenPlayer -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY | Out-Null
    adb shell cmd statusbar expand-notifications | Out-Null
    Start-Sleep -Seconds 1
    $anrBefore10 = Get-AmAnrCount -Package $Package
    for ($i = 1; $i -le 20; $i++) {
        adb shell input keyevent 87 | Out-Null
        Start-Sleep -Milliseconds 200
    }
    adb shell cmd statusbar collapse | Out-Null
    Start-Sleep -Seconds 3
    $pid10 = Get-AppPid -Package $Package
    $anrAfter10 = Get-AmAnrCount -Package $Package
    $verdict10 = if ($anrAfter10 -le $anrBefore10 -and $pid10) { "PASS" } else { "FAIL" }
    Record-L4 "#10" "burst with shade open -> no ANR" $verdict10 "" "am_anr delta=$(($anrAfter10 - $anrBefore10)), pid=$pid10"

    # ------------------------------------------------------------------ #11 diacritic search
    Write-Output ""
    Write-Output "=== #11 diacritic search matches the plain ASCII form ==="
    Write-Output "In Library -> Search, pick a song or artist that carries an accent (Motörhead,"
    Write-Output "Sigur Rós, Björk) and type it WITHOUT the accent. The upstream scan folds the"
    Write-Output "accent into a *_normalized column, so the plain form has to find it."
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-11-search-query.png")
    $v11 = Confirm-WithHuman "Press Enter when done - did the plain-ASCII query find the accented song/artist?"
    Invoke-AppScreenshot -Path (Join-Path $OutDir "l4-11-search-result.png")
    Record-L4 "#11" "diacritic search matches plain ASCII" $v11 "l4-11-search-query.png, l4-11-search-result.png"
}
catch {
    Record-L4 "ERR" "harness error" "FAIL" "" $_.Exception.Message
    Write-Output "ERROR: $($_.Exception.Message)"
}
finally {
    Restore-Screen $screenT
}

# --- report ---------------------------------------------------------------------------------------
$md = @("# L4 behaviour acceptance results", "", "date: $(Get-Date -Format 'yyyy-MM-dd HH:mm')", "",
        "| # | scenario | verdict | evidence | note |", "| --- | --- | --- | --- | --- |")
foreach ($r in $results) {
    $md += ("| {0} | {1} | {2} | {3} | {4} |" -f $r.Item, $r.Name, $r.Verdict, $r.Evidence, $r.Note)
}
$failCount = @($results | Where-Object { $_.Verdict -eq "FAIL" }).Count
$skipCount = @($results | Where-Object { $_.Verdict -eq "SKIPPED" }).Count
# PASS means all eleven items were actually checked. An unattended run leaves the seven human
# items SKIPPED, and calling that PASS is how a checklist ends up certifying nothing - so it is PARTIAL.
$overall = if ($failCount -gt 0) { "FAIL" } elseif ($skipCount -gt 0) { "PARTIAL" } else { "PASS" }
$md += ""
$md += "L4 OVERALL: $overall  (failures=$failCount, skipped=$skipCount of $($results.Count))"
if ($skipCount -gt 0) {
    $md += ""
    $md += "SKIPPED items were not verified. Re-run without ``-SkipInteractive`` (needs ears/eyes) before treating L4 as passed."
}
$md | Set-Content -Path (Join-Path $OutDir "l4-results.md")
$md | ForEach-Object { Write-Output $_ }
exit $(switch ($overall) { "PASS" { 0 } "PARTIAL" { 2 } default { 1 } })
