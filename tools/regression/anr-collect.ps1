# Pulls the ANR traces of the app off the device.
#
# /data/anr is only readable by root/system, so this needs `adb root` (or a userdebug
# build). Traces are named anr_<pid>_<timestamp>, one file per ANR event.
#
# It also saves the `am_anr` events of the run next to the traces: the trace files alone do
# not say how many ANRs the system actually raised, and that count is what an acceptance run
# reports on.
#
# Usage:
#   pwsh -File anr-collect.ps1                      # newest 10 traces for the app
#   pwsh -File anr-collect.ps1 -ProcessId 5419 -Count 20
#   pwsh -File anr-collect.ps1 -OutDir dist/anr-200ms

param(
    [string]$Package = "app.simple.felicity",
    [int]$ProcessId = 0,
    [int]$Count = 10,
    [string]$OutDir = "dist/anr"
)

$ErrorActionPreference = "Stop"

$id = (adb shell id 2>&1 | Out-String)
if ($id -notmatch "uid=0") {
    Write-Host "==> Requesting root..."
    adb root | Out-Null
    Start-Sleep -Seconds 2
    adb wait-for-device | Out-Null
    $id = (adb shell id 2>&1 | Out-String)
    if ($id -notmatch "uid=0") {
        Write-Host "==> Still not root. /data/anr is unreadable without it."
        Write-Host "    Use a userdebug/eng build or 'adb root' on an emulator; on a retail device the"
        Write-Host "    traces cannot be pulled, only counted through 'logcat -b events'."
    }
}

if (-not $ProcessId) {
    $raw = (adb shell "pidof $Package" 2>&1 | Out-String).Trim()
    if ($raw -match "^\d+") { $ProcessId = [int]$raw }
}
if (-not $ProcessId) {
    Write-Host "==> $Package is not running; pass -ProcessId to read traces of a finished process."
    $ProcessId = 0
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

# The event log is the authoritative count of ANR dialogs; keep it beside the traces.
$events = Join-Path $OutDir "am_anr-events.txt"
(adb shell logcat -b events -d -s am_anr 2>&1 | Out-String) | Set-Content -Path $events
$anrCount = ([regex]::Matches((Get-Content $events -Raw), "am_anr.*?" + [regex]::Escape($Package))).Count
Write-Host "am_anr events for $Package in the buffer: $anrCount  ($events)"

$tracePattern = if ($ProcessId) { "^anr_$($ProcessId)_" } else { "^anr_\d+_" }
$all = (adb shell "ls /data/anr" 2>&1 | Out-String) -split "`r?`n" | Where-Object { $_ -match "^anr_" }
$mine = $all | Where-Object { $_ -match $tracePattern } | Sort-Object | Select-Object -Last $Count

if (-not $mine) {
    Write-Host ""
    Write-Host "No ANR traces found for $(if ($ProcessId) { "PID $ProcessId" } else { "any process" }). Newest on device:"
    $all | Sort-Object | Select-Object -Last 5
    exit 1
}

Write-Host "Pulling $($mine.Count) trace(s) into $OutDir"
foreach ($name in $mine) {
    $target = Join-Path $OutDir $name
    adb pull "/data/anr/$name" $target | Out-Null
    $subject = (Get-Content $target -TotalCount 1) -replace "^Subject: ", ""
    Write-Host ("  {0}  {1}" -f $name, $subject.Substring(0, [Math]::Min(96, $subject.Length)))
}

Write-Host ""
Write-Host "Summarise with: python anr-summarize.py $OutDir"
