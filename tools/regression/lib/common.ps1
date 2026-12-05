<#
.SYNOPSIS
    Shared helpers for the Felicity regression harness (#213 / #224, PRs #222 / #223 / #225).

.DESCRIPTION
    Everything the per-layer runners need: adb plumbing (device check, PID, media session,
    meminfo sampling, tombstones), the cold-start precondition used by L2/L3/L4, screenshot /
    logcat capture, preferences backup and a small verdict bookkeeping API.

    The verdict API separates "collect evidence" from "judge evidence" so the analyzers can be
    self-tested offline against the historical evidence files in dist/ (see selftest.ps1).
#>

$script:DefaultPackage = "app.simple.felicity"

# ------------------------------------------------------------------------------------------------
# Paths / toolchain
# ------------------------------------------------------------------------------------------------

function Get-RepoRoot {
    # lib/ sits one level below tools/regression, so the repo root is two levels up.
    return (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path
}

function Resolve-Jdk {
    # Gradle needs JDK 17+ (the project compiles to 21). Probe -JavaHome, JAVA_HOME, the usual
    # local JDK locations and finally `java` on PATH - the last one is frequently an old JRE
    # that only fails much later inside Gradle, so every candidate is version-checked here.
    param([string]$JavaHome = "")

    $candidates = New-Object System.Collections.Generic.List[string]
    foreach ($c in @(
            $JavaHome,
            $env:JAVA_HOME,
            (Join-Path $HOME ".jdks/jbr-25"),
            (Join-Path $HOME ".jdks/jbr-21"),
            (Join-Path $HOME ".jdks/jbr-17"),
            "$env:ProgramFiles\Android\Android Studio\jbr",
            "$env:LOCALAPPDATA\Programs\Android Studio\jbr",
            "$env:ProgramFiles\Java\jdk-21",
            "$env:ProgramFiles\Java\jdk-17"
        )) {
        if ($c -and (Test-Path (Join-Path $c "bin/java.exe"))) { $candidates.Add($c) }
    }
    # Any jdk-* dropped in the local temp folder (how CI-style downloads land here).
    foreach ($glob in @("$env:LOCALAPPDATA\Temp\jdk\jdk-*", "$HOME\.jdks\*")) {
        foreach ($d in @(Get-Item $glob -ErrorAction SilentlyContinue)) {
            if (Test-Path (Join-Path $d.FullName "bin/java.exe")) { $candidates.Add($d.FullName) }
        }
    }
    $onPath = (Get-Command java -ErrorAction SilentlyContinue)
    if ($onPath) { $candidates.Add((Split-Path -Parent (Split-Path -Parent $onPath.Source))) }

    foreach ($jdk in ($candidates | Select-Object -Unique)) {
        $ver = (& (Join-Path $jdk "bin/java.exe") -version 2>&1 | Out-String)
        $m = [regex]::Match($ver, 'version "(\d+)')
        if ($m.Success -and [int]$m.Groups[1].Value -ge 17) {
            $env:JAVA_HOME = $jdk
            $env:PATH = "$(Join-Path $jdk 'bin');$env:PATH"
            return $jdk
        }
    }
    throw "No JDK 17+ found (tried -JavaHome, JAVA_HOME, ~/.jdks, Android Studio's JBR and PATH). Pass -JavaHome."
}

# ------------------------------------------------------------------------------------------------
# Git Bash environment
# ------------------------------------------------------------------------------------------------

function Initialize-BashEnvironment {
    # PowerShell does not export HOME, so a Git Bash child falls back to /home/<user> from
    # /etc/passwd. Two things break because of that: build-release.sh looks for the debug keystore
    # under $HOME/.android (not there), and gradlew resolves GRADLE_USER_HOME to a second, empty
    # ~/.gradle and re-downloads the distribution. Point HOME at the Windows profile in POSIX form.
    if ($env:USERPROFILE -and (Test-Path (Join-Path $env:USERPROFILE ".android\debug.keystore"))) {
        $posix = ($env:USERPROFILE -replace '\\', '/')
        $posix = [regex]::Replace($posix, '^([A-Za-z]):', { param($m) "/" + $m.Groups[1].Value.ToLower() })
        if ($env:HOME -ne $posix) {
            $env:HOME = $posix
            Write-Output "HOME = $posix (for bash)"
        }
    }
    # build-release.sh needs the SDK; prefer local.properties, which is what Gradle itself reads.
    if (-not $env:ANDROID_HOME) {
        $localProps = Join-Path (Get-RepoRoot) "local.properties"
        if (Test-Path $localProps) {
            $m = [regex]::Match((Get-Content $localProps -Raw), 'sdk\.dir=(.+)')
            if ($m.Success) { $env:ANDROID_HOME = $m.Groups[1].Value.Trim() }
        }
    }
}

# ------------------------------------------------------------------------------------------------
# Device / process plumbing
# ------------------------------------------------------------------------------------------------

function Test-AdbDevice {
    $raw = (adb devices 2>&1 | Out-String)
    if ($raw -notmatch '(?m)^\S+\s+device\r?$') {
        throw "No adb device in 'device' state. Got:`n$raw"
    }
    return $true
}

function Get-AppPid {
    param([string]$Package = $script:DefaultPackage)
    $raw = (adb shell "pidof $Package" 2>&1 | Out-String).Trim()
    if ($raw -match '^\d+$') { return $raw }
    return $null
}

function Get-SessionSnapshot {
    # State and active item id of the app's media session. Liveness signal and end-to-end
    # "did the queue move" delta - never a per-press counter (a press is not a track change).
    param([string]$Package = $script:DefaultPackage)
    $dump = (adb shell dumpsys media_session 2>&1 | Out-String)
    $anchor = $dump.IndexOf("Media button session is $Package")
    if ($anchor -lt 0) { $anchor = $dump.IndexOf("package=$Package") }
    if ($anchor -lt 0) { return $null }

    $tail = $dump.Substring($anchor)
    $state = [regex]::Match($tail, 'state=PlaybackState \{state=([A-Z_]+)')
    $item = [regex]::Match($tail, 'active item id=(-?\d+)')
    return [pscustomobject]@{
        State = if ($state.Success) { $state.Groups[1].Value } else { "?" }
        Item  = if ($item.Success) { [int]$item.Groups[1].Value } else { $null }
    }
}

function Get-MemSampleKB {
    # One dumpsys meminfo round trip parsed into the numbers the L2 verdicts need.
    # App Summary rows are used ("Java Heap:" / "Native Heap:" / "TOTAL PSS:"), in KB.
    param([string]$procId)
    if (-not $procId) {
        return [pscustomobject]@{ PssKb = -1; NativeKb = -1; JavaKb = -1; RssKb = -1; HwmKb = -1 }
    }
    $out = (adb shell dumpsys meminfo $procId 2>&1 | Out-String)
    $java   = [regex]::Match($out, 'Java Heap:\s+(\d+)')
    $native = [regex]::Match($out, 'Native Heap:\s+(\d+)')
    $pss    = [regex]::Match($out, 'TOTAL PSS:\s+(\d+)')
    return [pscustomobject]@{
        PssKb    = if ($pss.Success)    { [int]$pss.Groups[1].Value }    else { -1 }
        NativeKb = if ($native.Success) { [int]$native.Groups[1].Value } else { -1 }
        JavaKb   = if ($java.Success)   { [int]$java.Groups[1].Value }   else { -1 }
        RssKb    = -1
        HwmKb    = -1
    }
}

function Get-VmStatusKB {
    param([string]$procId)
    if (-not $procId) {
        return [pscustomobject]@{ RssKb = -1; HwmKb = -1 }
    }
    $raw = (adb shell "cat /proc/$procId/status 2>/dev/null" 2>&1 | Out-String)
    $rss = [regex]::Match($raw, 'VmRSS:\s+(\d+)')
    $hwm = [regex]::Match($raw, 'VmHWM:\s+(\d+)')
    return [pscustomobject]@{
        RssKb = if ($rss.Success) { [int]$rss.Groups[1].Value } else { -1 }
        HwmKb = if ($hwm.Success) { [int]$hwm.Groups[1].Value } else { -1 }
    }
}

function Wait-TopResumed {
    param([string]$Package = $script:DefaultPackage, [int]$TimeoutSec = 20)
    for ($i = 0; $i -lt $TimeoutSec; $i++) {
        $act = (adb shell dumpsys activity activities 2>&1 | Out-String)
        if ($act -match [regex]::Escape("topResumedActivity") -and $act -match [regex]::Escape($Package)) {
            return $true
        }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Wait-SessionState {
    param(
        [string]$Package = $script:DefaultPackage,
        [string]$WantedState = "PLAYING",
        [int]$TimeoutSec = 25
    )
    for ($i = 0; $i -lt $TimeoutSec; $i++) {
        $snap = Get-SessionSnapshot -Package $Package
        if ($null -ne $snap -and $snap.State -eq $WantedState) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Get-UiNodeBounds {
    # Center of the first node with the given resource-id, from a uiautomator dump.
    param([string]$ResourceId)
    $xml = (adb exec-out uiautomator dump /dev/tty 2>$null | Out-String)
    # resource-id="app.simple.felicity:id/mini_player" ... bounds="[0,2548][1272,2800]"
    $pattern = 'resource-id="' + [regex]::Escape($ResourceId) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
    $m = [regex]::Match($xml, $pattern, 'Singleline')
    if (-not $m.Success) { return $null }
    $x1 = [int]$m.Groups[1].Value; $y1 = [int]$m.Groups[2].Value
    $x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
    return [pscustomobject]@{
        X = [int](($x1 + $x2) / 2)
        Y = [int](($y1 + $y2) / 2)
        Text = $m.Value
    }
}

function Open-PlayerScreen {
    # Bring the full-screen player up by tapping the mini player. Coordinates are for the
    # reference device (OnePlus PLR110, 1272x2800); the mini_player node is preferred when
    # the UI dump can find it.
    param(
        [string]$Package = $script:DefaultPackage,
        [int]$MiniPlayerX = 636,
        [int]$MiniPlayerY = 2674
    )
    $node = $null
    try { $node = Get-UiNodeBounds -ResourceId "$Package`:id/mini_player" } catch { $node = $null }
    if ($null -ne $node) {
        adb shell input tap $node.X $node.Y | Out-Null
    } else {
        adb shell input tap $MiniPlayerX $MiniPlayerY | Out-Null
    }
}

function Invoke-ColdStart {
    # Plan precondition for L2/L3 (§5.1 / §6.1): a *cold* process. Reusing a warm process makes
    # the memory numbers meaningless (the previous round's cache starts at ~476 MB).
    param(
        [string]$Package = $script:DefaultPackage,
        [switch]$OpenPlayer,
        [int]$MiniPlayerX = 636,
        [int]$MiniPlayerY = 2674,
        [int]$LaunchTimeoutSec = 25,
        [int]$PlayTimeoutSec = 30
    )
    adb shell am force-stop $Package
    Start-Sleep -Seconds 2
    adb shell am start -n "$Package/.activities.MainActivity" | Out-Null
    if (-not (Wait-TopResumed -Package $Package -TimeoutSec $LaunchTimeoutSec)) {
        throw "App did not reach topResumedActivity within ${LaunchTimeoutSec}s."
    }
    if ($OpenPlayer) {
        Start-Sleep -Seconds 2
        Open-PlayerScreen -Package $Package -MiniPlayerX $MiniPlayerX -MiniPlayerY $MiniPlayerY
        Start-Sleep -Seconds 3
    }
    $snap = Get-SessionSnapshot -Package $Package
    if ($null -eq $snap -or $snap.State -ne "PLAYING") {
        adb shell input keyevent 85 | Out-Null
    }
    if (-not (Wait-SessionState -Package $Package -WantedState "PLAYING" -TimeoutSec $PlayTimeoutSec)) {
        throw "Playback did not reach PLAYING within ${PlayTimeoutSec}s."
    }
    return Get-AppPid -Package $Package
}

# ------------------------------------------------------------------------------------------------
# Screen / capture / tombstones
# ------------------------------------------------------------------------------------------------

function Set-ScreenAwake {
    # A locked screen stops the player activity and the media keys stop being forwarded.
    # Mirrors run-smoke-tests.sh: keep the screen on, restore the timeout on exit.
    $orig = (adb shell settings get system screen_off_timeout 2>&1 | Out-String).Trim()
    adb shell input keyevent KEYCODE_WAKEUP | Out-Null
    adb shell wm dismiss-keyguard | Out-Null
    adb shell svc power stayon true | Out-Null
    adb shell settings put system screen_off_timeout 1800000 | Out-Null
    return $orig
}

function Restore-Screen {
    param([string]$OriginalTimeout)
    if ($OriginalTimeout -match '^\d+$') {
        adb shell settings put system screen_off_timeout $OriginalTimeout | Out-Null
    }
    adb shell svc power stayon false | Out-Null
}

function Invoke-AppScreenshot {
    # screencap to /sdcard then pull: a host-side `adb exec-out screencap -p > file` mangles
    # binary output under PowerShell redirects.
    param([string]$Path)
    $dir = Split-Path -Parent $Path
    if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $tmp = "/sdcard/felicity-regression-shot.png"
    adb shell screencap -p $tmp | Out-Null
    adb pull $tmp $Path | Out-Null
    adb shell rm $tmp | Out-Null
}

function Start-LogcatCapture {
    param([string]$LogFile)
    $dir = Split-Path -Parent $LogFile
    if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    adb logcat -c 2>$null | Out-Null
    return (Start-Process -FilePath "adb" -ArgumentList "logcat", "-v", "threadtime" `
        -RedirectStandardOutput $LogFile -NoNewWindow -PassThru)
}

function Stop-LogcatCapture {
    param($Process)
    if ($Process -and -not $Process.HasExited) {
        Stop-Process -Id $Process.Id -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 500
    }
}

function Get-AnrEventText {
    param([string]$Package = $script:DefaultPackage)
    return (adb shell logcat -b events -d -s am_anr 2>&1 | Out-String)
}

function Get-AmAnrCount {
    param([string]$Package = $script:DefaultPackage, [string]$procId = $null)
    $raw = Get-AnrEventText -Package $Package
    if ($procId) {
        return ([regex]::Matches($raw, "am_anr.*?,\s*$procId,")).Count
    }
    return ([regex]::Matches($raw, "am_anr.*?" + [regex]::Escape($Package))).Count
}

function Get-TombstoneInventory {
    # name + mtime of every file in /data/tombstones; used as the before/after baseline so the
    # L2 run can prove it created no new native abort (#223's copy-on-cache race is sporadic).
    $raw = (adb shell "ls -la /data/tombstones/" 2>&1 | Out-String)
    $list = @()
    foreach ($line in ($raw -split "`r?`n")) {
        if ($line -match '^-\S+\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2})\s+(tombstone_\S+)$') {
            $list += [pscustomobject]@{ Name = $Matches[3]; SizeKb = [int]$Matches[1]; Mtime = $Matches[2] }
        }
    }
    return $list
}

function Get-NewTombstones {
    param($Before, $After)
    $beforeNames = @($Before | ForEach-Object { $_.Name })
    return @($After | Where-Object { $beforeNames -notcontains $_.Name })
}

function Test-TombstoneRelevant {
    # A new tombstone only counts against us if it belongs to the app (or is the known
    # #223 free'd-bitmap abort); unrelated system crashes must not fail the suite.
    param([string]$LocalPath, [string]$Package = $script:DefaultPackage)
    if (-not (Test-Path $LocalPath)) { return $false }
    $text = (Get-Content $LocalPath -Raw -ErrorAction SilentlyContinue)
    if ($null -eq $text) { return $false }
    return ($text -match [regex]::Escape($Package) -or $text -match "invalid/free'd bitmap")
}

# ------------------------------------------------------------------------------------------------
# Preferences (root device only) - backup / restore so the suite can be invasive safely
# ------------------------------------------------------------------------------------------------

function Backup-AppPrefs {
    param([string]$Package = $script:DefaultPackage, [string]$DestDir)
    if ($DestDir -and -not (Test-Path $DestDir)) { New-Item -ItemType Directory -Force -Path $DestDir | Out-Null }
    # No MSYS2_ARG_CONV_EXCL here: that only matters for adb launched from bash. pwsh starts
    # adb.exe directly, so /data/... is passed through untouched.
    adb pull "/data/data/$Package/shared_prefs/Preferences.xml" (Join-Path $DestDir "Preferences-backup.xml") | Out-Null
    adb pull "/data/data/$Package/shared_prefs/PreferencesSecured.xml" (Join-Path $DestDir "PreferencesSecured-backup.xml") 2>$null | Out-Null
}

function Restore-AppPrefs {
    param([string]$Package = $script:DefaultPackage, [string]$SrcDir)
    $local = Join-Path $SrcDir "Preferences-backup.xml"
    if (-not (Test-Path $local)) { throw "No preferences backup found in $SrcDir" }
    Push-AppPrefsFile -Package $Package -LocalFile $local
    adb shell am force-stop $Package
}

function Push-AppPrefsFile {
    # Root-only: replace the app's Preferences.xml, keeping owner/mode/SELinux label right.
    param([string]$Package = $script:DefaultPackage, [string]$LocalFile)
    $owner = (adb shell "stat -c '%U:%G' /data/data/$Package/shared_prefs/Preferences.xml" 2>&1 | Out-String).Trim()
    if ($owner -notmatch '^\S+:\S+$') { $owner = "u0_a810:u0_a810" }
    adb push $LocalFile /data/local/tmp/felicity-reg-prefs.xml | Out-Null
    adb shell "cat /data/local/tmp/felicity-reg-prefs.xml > /data/data/$Package/shared_prefs/Preferences.xml" | Out-Null
    adb shell "chown $owner /data/data/$Package/shared_prefs/Preferences.xml; chmod 660 /data/data/$Package/shared_prefs/Preferences.xml; restorecon /data/data/$Package/shared_prefs/Preferences.xml; rm /data/local/tmp/felicity-reg-prefs.xml" | Out-Null
}

# ------------------------------------------------------------------------------------------------
# Verdict bookkeeping
# ------------------------------------------------------------------------------------------------

function New-VerdictSet { return New-Object System.Collections.Generic.List[object] }

function Add-Verdict {
    # Kind: HARD = gate, SOFT = plan number we report but do not block on (stretch goals,
    # sawtooth peaks). Status: PASS / FAIL / WARN / SKIP.
    param($Set, [string]$Kind, [string]$Name, [string]$Status, [string]$Detail = "")
    $Set.Add([pscustomobject]@{ Kind = $Kind; Name = $Name; Status = $Status; Detail = $Detail })
}

function Get-OverallVerdict {
    param($Set)
    $hardFail = @($Set | Where-Object { $_.Kind -eq "HARD" -and $_.Status -eq "FAIL" })
    if ($hardFail.Count -gt 0) { return "FAIL" }
    if (@($Set | Where-Object { $_.Status -eq "WARN" }).Count -gt 0) { return "PASS-WARN" }
    return "PASS"
}

function Format-VerdictTable {
    param($Set)
    $lines = @()
    foreach ($v in $Set) {
        $lines += ("[{0}] {1,-6} {2}  {3}" -f $v.Kind, $v.Status, $v.Name, $v.Detail)
    }
    $lines += ("OVERALL: {0}" -f (Get-OverallVerdict $Set))
    return $lines
}

# Shared L3 verdict parser: reads the console output of anr-repro.ps1. Lives here so
# selftest.ps1 can exercise it offline with synthetic consoles.
function Read-AnrConsoleResult {
    param([string]$ConsoleText)
    $anr = [regex]::Match($ConsoleText, 'ANR = 0\s*:\s*(PASS|FAIL)')
    $hwm = [regex]::Match($ConsoleText, 'VmHWM <= \d+ MB\s*:\s*(PASS|FAIL)\s*\((\d+) MB\)')
    $pidLine = [regex]::Match($ConsoleText, 'Same PID throughout\s*:\s*(PASS|FAIL)')
    $gate = [regex]::Match($ConsoleText, 'Track advance gate\s*:\s*(PASS|FAIL)')
    $adv = [regex]::Match($ConsoleText, 'Track advance\s*:\s*\+(\d+) item')
    $wrap = $ConsoleText -match 'Track advance\s*:\s*wrapped the queue'
    $art = [regex]::Match($ConsoleText, 'Art requests\s*:\s*(\d+) total.*max (\d+) in one')
    $hwmOnly = [regex]::Match($ConsoleText, 'RSS at end\s*:\s*\d+ MB \(HWM (\d+) MB\)')
    return [pscustomobject]@{
        AnrPass    = ($anr.Success -and $anr.Groups[1].Value -eq "PASS")
        HwmMb      = if ($hwm.Success) { [int]$hwm.Groups[2].Value } elseif ($hwmOnly.Success) { [int]$hwmOnly.Groups[1].Value } else { -1 }
        PidPass    = ($pidLine.Success -and $pidLine.Groups[1].Value -eq "PASS")
        # anr-repro only prints the gate line when it fails; a missing line means PASS.
        AdvanceGatePass = -not ($gate.Success -and $gate.Groups[1].Value -eq "FAIL")
        Advance    = if ($adv.Success) { [int]$adv.Groups[1].Value } elseif ($wrap) { -1 } else { $null }
        Wrapped    = [bool]$wrap
        ArtMax     = if ($art.Success) { [int]$art.Groups[2].Value } else { $null }
        Raw        = $ConsoleText
    }
}
