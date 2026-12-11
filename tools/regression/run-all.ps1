<#
.SYNOPSIS
    Regression suite for the whole project. Fast by default; the long device reproductions are
    opt-in.

.DESCRIPTION
    Profiles:

      quick (default)  S0  harness self-test (offline, ~10 s)
                       U   JVM unit tests, every module that has them (~1 min warm)
                       I   instrumented tests: music, engine, shared (~3 min)

      full             quick + L1 merge/compile rehearsal + B build APKs
                       + L2 #213 long-run stress (3 x 200 NEXT @2500 ms, ~45 min)
                       + L3 #224 rapid-skip ANR (3 x 300 @200 ms, ~10 min)
                       + L4 behaviour checklist (~5 min)

      -Coverage        adds layer C (Kover line/branch coverage). Off by default in both profiles:
                       it re-runs the unit tests under the coverage agent, so it roughly doubles
                       the cost of U.

    Why the split: U and I are deterministic and cheap, and they cover everything that can
    regress in ordinary work. L2/L3 are long-running reproductions of two specific issues (#213
    OOM, #224 ANR); they take most of an hour and are only meaningful when you are working on
    those code paths or preparing a release. L4 needs ears and eyes for seven of its eleven items.

    Evidence lands under dist/regression/<RunId>/ (gitignored). Nothing is read from dist/ -
    the fixtures the self-test needs ship in tools/regression/fixtures.

    Verdicts. Each layer ends with "<LAYER> OVERALL: PASS|FAIL|PARTIAL|SKIPPED" and that word, not
    the exit code, decides the row in the report:

      PASS      ran, everything it claims to cover was verified
      FAIL      ran and found a regression
      PARTIAL   ran, but part of it was never exercised (unattended L4 leaves the human items
                SKIPPED; a release APK that could not be built) - explicitly *not* a pass
      SKIPPED   could not run at all (pinned git refs gone, layer disabled by a -Skip switch)

    Exit codes: 0 = PASS, 2 = PARTIAL, 1 = FAIL.

.EXAMPLE
    pwsh -File tools/regression/run-all.ps1                  # quick, ~4 min
    pwsh -File tools/regression/run-all.ps1 -Profile full    # everything, ~1 h
    pwsh -File tools/regression/run-all.ps1 -SkipI           # unit tests only
    pwsh -File tools/regression/run-all.ps1 -RunId 2026-12-05-1600 -ReportOnly
#>
param(
    [ValidateSet("quick", "full")]
    [string]$Profile = "quick",
    [string]$RunId = (Get-Date -Format "yyyy-MM-dd-HHmm"),
    [string]$OutRoot = "",
    [switch]$SkipS0,
    [switch]$SkipU,
    [switch]$SkipI,
    [switch]$SkipL1,
    [switch]$SkipBuild,
    [switch]$SkipL2,
    [switch]$SkipL3,
    [switch]$SkipL4,
    [switch]$InteractiveL4,
    [switch]$Coverage,
    [int]$L2Rounds = 3,
    [int]$L3Rounds = 3,
    [int]$L2Iterations = 200,
    [int]$L3Iterations = 300,
    [switch]$ReportOnly
)

$ErrorActionPreference = "Continue"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

if (-not $OutRoot) { $OutRoot = "dist/regression/$RunId" }
if (-not (Test-Path $OutRoot)) { New-Item -ItemType Directory -Force -Path $OutRoot | Out-Null }
$OutRoot = (Resolve-Path $OutRoot).Path

$repoRoot = Get-RepoRoot
Set-Location $repoRoot

$rows = New-Object System.Collections.Generic.List[object]

function Add-Result {
    param([string]$Layer, [string]$Name, [string]$Verdict, [string]$Evidence = "")
    $rows.Add([pscustomobject]@{ Layer = $Layer; Name = $Name; Verdict = $Verdict; Evidence = $Evidence })
}

function Get-DeviceLine {
    $model = ((adb shell getprop ro.product.model 2>&1 | Out-String).Trim() -split "`r?`n")[0]
    $rel = ((adb shell getprop ro.build.version.release 2>&1 | Out-String).Trim() -split "`r?`n")[0]
    $pkg = (adb shell dumpsys package app.simple.felicity 2>&1 | Out-String)
    $ver = [regex]::Match($pkg, 'versionName=(\S+)')
    $verText = if ($ver.Success) { $ver.Groups[1].Value } else { "not installed" }
    return "device: $model / Android $rel / app $verText"
}

function Invoke-Step {
    # One layer. A throwing runner is caught here so a broken layer cannot abort the run before
    # the later layers produce evidence - it is recorded as a FAIL instead.
    param([string]$Layer, [string]$Name, [scriptblock]$Body)
    Write-Output ""
    Write-Output "================================================================"
    Write-Output "== $Layer  $Name"
    Write-Output "================================================================"
    try { & $Body }
    catch {
        Write-Output "ERROR in ${Layer}: $($_.Exception.Message)"
        Add-Result $Layer "$Name (harness error)" "FAIL" ""
    }
}

# --- report ---------------------------------------------------------------------------------------

function Get-OverallVerdict {
    # Every runner ends with "<LAYER> OVERALL: PASS|FAIL|PARTIAL|SKIPPED". That word is the
    # authority, not the exit code: an exit code cannot distinguish "ran and passed" from "could
    # not run at all" (SKIPPED) or "ran, but part of it was never exercised" (PARTIAL). Reading the
    # word is also what makes -ReportOnly agree with a live run, since both end up parsing text.
    #
    # Two details matter:
    #  - the layer token is required, because tools that the layers call print a bare
    #    "OVERALL: ..." line of their own (stress-next-213.ps1 does, and selftest.ps1 echoes it
    #    while replaying the un-fixed baseline, where FAIL is the *expected* result);
    #  - the last match wins, because a layer's own verdict is printed after whatever it wrapped.
    param([string]$Text, [int]$ExitCode = 0)
    if ($null -eq $Text) { $Text = "" }
    $all = [regex]::Matches($Text, '(?m)^\s*[A-Za-z][A-Za-z0-9]*\s+OVERALL:\s*(PASS|FAIL|PARTIAL|SKIPPED)\b')
    if ($all.Count -gt 0) { return $all[$all.Count - 1].Groups[1].Value }
    # No verdict line at all: the layer died before it could judge itself.
    return $(if ($ExitCode -eq 0) { "PASS" } else { "FAIL" })
}

function Get-VerdictFromEvidence {
    # Rebuild the report from what is on disk, without touching the device. Used by -ReportOnly so
    # a single re-run layer does not force a repeat of the others, and so the report can never
    # disagree with the evidence files.
    param([string]$Root)
    $found = @()

    $map = @(
        @{ File = "s0-selftest.txt"; Layer = "S0"; Name = "harness self-test (offline)" },
        @{ File = "u-unit-console.txt"; Layer = "U"; Name = "JVM unit tests (all modules)" },
        @{ File = "i-instrumented-console.txt"; Layer = "I"; Name = "instrumented tests (music, engine, shared)" },
        @{ File = "l1/l1-merge-check.txt"; Layer = "L1"; Name = "merge #222->#223->#225 + 4-module compile" },
        @{ File = "l2/l2-summary.txt"; Layer = "L2"; Name = "stress #213" },
        @{ File = "l3/l3-summary.txt"; Layer = "L3"; Name = "rapid-skip #224" },
        @{ File = "l4/l4-results.md"; Layer = "L4"; Name = "behaviour checklist" },
        @{ File = "coverage/coverage.md"; Layer = "C"; Name = "line/branch coverage (no threshold)" }
    )
    foreach ($entry in $map) {
        $path = Join-Path $Root $entry.File
        if (-not (Test-Path $path)) { continue }
        $text = Get-Content $path -Raw
        $found += [pscustomobject]@{
            Layer    = $entry.Layer
            Name     = $entry.Name
            Verdict  = (Get-OverallVerdict -Text $text)
            Evidence = $path
        }
    }
    $apkDir = Join-Path $Root "apks"
    if ((Test-Path $apkDir) -and @(Get-ChildItem $apkDir -Filter "*.apk" -ErrorAction SilentlyContinue).Count -gt 0) {
        $found += [pscustomobject]@{ Layer = "B"; Name = "release + debug APKs from HEAD"; Verdict = "PASS"; Evidence = $apkDir }
    }
    return $found
}

function Write-Report {
    param($ResultRows, [string]$ProfileName)
    $failCount = @($ResultRows | Where-Object { $_.Verdict -eq "FAIL" }).Count
    $skipCount = @($ResultRows | Where-Object { $_.Verdict -eq "SKIPPED" }).Count
    $partialCount = @($ResultRows | Where-Object { $_.Verdict -eq "PARTIAL" }).Count
    # A PARTIAL layer is not a pass: part of it was never exercised (unattended L4, or the release
    # APK was skipped because its build script is not in the repo). Reporting that as PASS is how a
    # suite lies to you, so it gets its own word and its own exit code.
    $overall = if ($failCount -gt 0) { "FAIL" } elseif ($partialCount -gt 0) { "PARTIAL" } else { "PASS" }

    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add("# Felicity regression run - $RunId")
    $lines.Add("")
    $lines.Add("- profile **$ProfileName**")
    $lines.Add("- $(Get-DeviceLine)")
    $lines.Add("- HEAD ``$((git rev-parse --short HEAD).Trim())`` branch ``$((git rev-parse --abbrev-ref HEAD).Trim())``")
    $lines.Add("- finished $(Get-Date -Format 'yyyy-MM-dd HH:mm')  evidence root ``$OutRoot``")
    $lines.Add("")
    $lines.Add("| layer | check | verdict | evidence |")
    $lines.Add("| --- | --- | --- | --- |")
    foreach ($r in $ResultRows) {
        $ev = if ($r.Evidence) { "``" + $r.Evidence.Replace($OutRoot, ".") + "``" } else { "" }
        $lines.Add(("| {0} | {1} | **{2}** | {3} |" -f $r.Layer, $r.Name, $r.Verdict, $ev))
    }
    $lines.Add("")
    $lines.Add("OVERALL: **$overall**  (failures=$failCount, partial=$partialCount, skipped=$skipCount)")
    if ($partialCount -gt 0) {
        $lines.Add("")
        $lines.Add("PARTIAL layers ran but did not verify everything they claim to cover:")
        foreach ($r in ($ResultRows | Where-Object { $_.Verdict -eq "PARTIAL" })) {
            $lines.Add("- **$($r.Layer)** $($r.Name)")
        }
    }
    if ($ProfileName -eq "quick") {
        $lines.Add("")
        $lines.Add("Long layers (L1/L2/L3/L4) are not part of the quick profile; run with ``-Profile full``.")
    }

    $report = Join-Path $OutRoot "REPORT.md"
    $lines | Set-Content $report
    Write-Output ""
    Write-Output "================== SUMMARY =================="
    $lines | ForEach-Object { Write-Output $_ }
    Write-Output "report: $report"
    $script:ReportVerdict = $overall
}

function Get-ExitCodeForVerdict {
    param([string]$Verdict)
    switch ($Verdict) {
        "PASS" { return 0 }
        "PARTIAL" { return 2 }
        default { return 1 }
    }
}

if ($ReportOnly) {
    $evidenceRows = Get-VerdictFromEvidence -Root $OutRoot
    if (-not $evidenceRows) { throw "No layer evidence under $OutRoot - nothing to report." }
    Write-Report $evidenceRows $Profile
    exit (Get-ExitCodeForVerdict $script:ReportVerdict)
}

Write-Output "regression run $RunId  (profile: $Profile)"
Write-Output (Get-DeviceLine)
Write-Output "HEAD: $((git rev-parse --short HEAD).Trim()) branch: $((git rev-parse --abbrev-ref HEAD).Trim())"
Write-Output "evidence root: $OutRoot"
Initialize-BashEnvironment

$doFull = $Profile -eq "full"

# --- S0 -------------------------------------------------------------------------------------------
if (-not $SkipS0) {
    Invoke-Step -Layer "S0" -Name "harness self-test (offline)" {
        $log = Join-Path $OutRoot "s0-selftest.txt"
        $out = (& (Join-Path $PSScriptRoot "selftest.ps1") 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content $log
        Write-Output $out
        Add-Result "S0" "harness self-test (judge can fail on old evidence)" (Get-OverallVerdict -Text $out -ExitCode $code) $log
    }
} else { Add-Result "S0" "harness self-test" "SKIPPED" "" }

# --- U: JVM unit tests, every module ----------------------------------------------------------------
if (-not $SkipU) {
    Invoke-Step -Layer "U" -Name "JVM unit tests (all modules)" {
        $log = Join-Path $OutRoot "u-unit-console.txt"
        $out = (& (Join-Path $PSScriptRoot "run-unit-tests.ps1") 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content $log
        Write-Output $out
        Add-Result "U" "JVM unit tests (9 modules)" (Get-OverallVerdict -Text $out -ExitCode $code) $log
    }
} else { Add-Result "U" "JVM unit tests" "SKIPPED" "" }

# --- C: coverage (opt-in, re-runs the unit tests under the Kover agent) ------------------------------
# Not part of either profile: it costs about what U costs again, and a number nobody acts on is not
# worth that on every run. -Coverage adds it when you are about to argue about test investment.
if ($Coverage) {
    Invoke-Step -Layer "C" -Name "coverage (Kover)" {
        $covDir = Join-Path $OutRoot "coverage"
        $out = (& (Join-Path $PSScriptRoot "coverage.ps1") -OutDir $covDir 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content (Join-Path $OutRoot "c-coverage-console.txt")
        Write-Output $out
        Add-Result "C" "line/branch coverage (no threshold)" (Get-OverallVerdict -Text $out -ExitCode $code) (Join-Path $covDir "coverage.md")
    }
} else { Add-Result "C" "coverage" "SKIPPED" "" }

# --- I: instrumented tests ---------------------------------------------------------------------------
if (-not $SkipI) {
    Invoke-Step -Layer "I" -Name "instrumented tests (music, engine, shared)" {
        $log = Join-Path $OutRoot "i-instrumented-console.txt"
        $out = (& (Join-Path $PSScriptRoot "run-instrumented.ps1") 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content $log
        Write-Output $out
        Add-Result "I" "instrumented (6 classes, 31 cases)" (Get-OverallVerdict -Text $out -ExitCode $code) $log
    }
} else { Add-Result "I" "instrumented tests" "SKIPPED" "" }

# --- full-only layers ---------------------------------------------------------------------------------
if ($doFull -and -not $SkipL1) {
    Invoke-Step -Layer "L1" -Name "merge rehearsal + compile gate" {
        $log = Join-Path $OutRoot "l1-console.txt"
        $l1dir = Join-Path $OutRoot "l1"
        $out = (& (Join-Path $PSScriptRoot "run-l1-merge-check.ps1") -OutDir $l1dir 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content $log
        Write-Output $out
        Add-Result "L1" "merge #222->#223->#225 + 4-module compile" (Get-OverallVerdict -Text $out -ExitCode $code) (Join-Path $l1dir "l1-merge-check.txt")
    }
} else { Add-Result "L1" "merge/compile gate" "SKIPPED" "" }

$apkDir = Join-Path $OutRoot "apks"
if ($doFull -and -not $SkipBuild) {
    Invoke-Step -Layer "B" -Name "build test APKs (release + debug)" {
        $out = (& (Join-Path $PSScriptRoot "build-test-apks.ps1") -Variant both -OutDir $apkDir 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content (Join-Path $OutRoot "b-build-console.txt")
        Write-Output $out
        Add-Result "B" "APKs from HEAD" (Get-OverallVerdict -Text $out -ExitCode $code) $apkDir
    }
} else { Add-Result "B" "build APKs" "SKIPPED" "" }

$relApk = Get-ChildItem $apkDir -Filter "*-release.apk" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
$dbgApk = Get-ChildItem $apkDir -Filter "*-debug.apk" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1

if ($doFull -and -not $SkipL2) {
    Invoke-Step -Layer "L2" -Name "stress 213 (release build)" {
        if ($relApk) { Write-Output "Installing $($relApk.Name)"; adb install -r $relApk.FullName | Out-Null }
        else { Write-Output "NOTE: no release APK - testing whatever is installed." }
        $l2dir = Join-Path $OutRoot "l2"
        $out = (& (Join-Path $PSScriptRoot "run-l2-stress.ps1") -Rounds $L2Rounds `
                -Iterations $L2Iterations -OutDir $l2dir 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content (Join-Path $OutRoot "l2-console.txt")
        Write-Output $out
        Add-Result "L2" "stress #213 ($L2Rounds x $L2Iterations @2500ms)" (Get-OverallVerdict -Text $out -ExitCode $code) $l2dir
    }
} else { Add-Result "L2" "stress #213" "SKIPPED" "" }

if ($doFull -and -not $SkipL3) {
    Invoke-Step -Layer "L3" -Name "rapid-skip ANR (debug build)" {
        if ($dbgApk) { Write-Output "Installing $($dbgApk.Name)"; adb install -r $dbgApk.FullName | Out-Null }
        $l3dir = Join-Path $OutRoot "l3"
        $out = (& (Join-Path $PSScriptRoot "run-l3-anr.ps1") -Rounds $L3Rounds `
                -Iterations $L3Iterations -OutDir $l3dir 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content (Join-Path $OutRoot "l3-console.txt")
        Write-Output $out
        Add-Result "L3" "rapid-skip #224 ($L3Rounds x $L3Iterations @200ms)" (Get-OverallVerdict -Text $out -ExitCode $code) $l3dir
    }
} else { Add-Result "L3" "rapid-skip #224" "SKIPPED" "" }

if ($doFull -and -not $SkipL4) {
    Invoke-Step -Layer "L4" -Name "behaviour checklist" {
        $l4dir = Join-Path $OutRoot "l4"
        $l4args = @{ OutDir = $l4dir }
        if (-not $InteractiveL4) { $l4args["SkipInteractive"] = $true }
        $out = (& (Join-Path $PSScriptRoot "l4-behavior.ps1") @l4args 2>&1 | Out-String)
        $code = $LASTEXITCODE
        $out | Set-Content (Join-Path $OutRoot "l4-console.txt")
        Write-Output $out
        $note = if ($InteractiveL4) { "" } else { " (unattended)" }
        Add-Result "L4" "behaviour checklist$note" (Get-OverallVerdict -Text $out -ExitCode $code) (Join-Path $l4dir "l4-results.md")
    }
} else { Add-Result "L4" "behaviour checklist" "SKIPPED" "" }

Write-Report $rows $Profile
exit (Get-ExitCodeForVerdict $script:ReportVerdict)
