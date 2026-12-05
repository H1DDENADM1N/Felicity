<#
.SYNOPSIS
    Self-test for the regression harness itself - no device needed.

.DESCRIPTION
    Three checks, all offline:

    1. Every .ps1 in this directory parses (PowerShell AST, catches syntax errors).
    2. anr-summarize.py compiles; the L3 console parser is exercised against a synthetic
       anr-repro output (all-pass and gate-fail variants).
    3. Historical evidence is re-judged:
         * the UN-FIXED baseline run (ab-baseline-213-n80, OOM + process death) must FAIL
         * the fixed run (ab-fix-213-n200-part1) must PASS
       This is the plan's anti-false-green requirement: a judge that cannot fail on the old
       evidence proves nothing.

    The evidence lives in fixtures/ (trimmed to the lines the judge reads, so the counts it
    reports are unchanged). Pass -EvidenceDir to replay against a real dist/ folder instead.

.EXAMPLE
    pwsh -File tools/regression/selftest.ps1
    pwsh -File tools/regression/selftest.ps1 -EvidenceDir dist
#>
param(
    [string]$EvidenceDir = (Join-Path $PSScriptRoot "fixtures")
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$fail = 0

# --- 1. syntax -------------------------------------------------------------------------------------
Write-Output "=== 1. PowerShell syntax ==="
foreach ($f in (Get-ChildItem $PSScriptRoot -Filter "*.ps1" -Recurse)) {
    $tokens = $null; $errors = $null
    [System.Management.Automation.Language.Parser]::ParseFile($f.FullName, [ref]$tokens, [ref]$errors) | Out-Null
    if ($errors.Count -gt 0) {
        $fail++
        Write-Output ("FAIL  {0}: {1}" -f $f.Name, ($errors[0].Message))
    } else {
        Write-Output ("pass  {0}" -f $f.FullName.Substring($PSScriptRoot.Length + 1))
    }
}

Write-Output ""
Write-Output "=== 2. python + L3 console parser ==="
$py = Join-Path $PSScriptRoot "anr-summarize.py"
# Compile in memory: py_compile would drop a __pycache__ into this directory, which is a tracked
# folder that should stay clean.
python -I -c "import sys; p=sys.argv[1]; compile(open(p, encoding='utf-8').read(), p, 'exec')" $py 2>&1 | Out-Null
if ($LASTEXITCODE -eq 0) { Write-Output "pass  anr-summarize.py compiles" } else { $fail++; Write-Output "FAIL  anr-summarize.py" }

$good = @"
=== result ===
RSS at end     : 800 MB (HWM 931 MB)
ANR dialogs    : 0

=== acceptance (#224) ===
ANR = 0              : PASS (0)
VmHWM <= 800 MB      : FAIL (931 MB)
Same PID throughout  : PASS
"@
$r = Read-AnrConsoleResult -ConsoleText $good
if ($r.AnrPass -and $r.PidPass -and $r.AdvanceGatePass -and $r.HwmMb -eq 931) {
    Write-Output "pass  L3 console parser: PASS lines recognised, HWM extracted"
} else { $fail++; Write-Output "FAIL  L3 console parser on all-pass sample: $($r | ConvertTo-Json -Compress)" }

$bad = @"
ANR = 0              : FAIL (3)
VmHWM <= 800 MB      : FAIL (1408 MB)
Same PID throughout  : PASS
Track advance gate   : FAIL - the run is not a valid comparison (see above)
"@
$r2 = Read-AnrConsoleResult -ConsoleText $bad
if (-not $r2.AnrPass -and -not $r2.AdvanceGatePass) {
    Write-Output "pass  L3 console parser: FAIL lines + advance-gate recognised"
} else { $fail++; Write-Output "FAIL  L3 console parser on gate-fail sample" }

# --- 3. historical evidence -------------------------------------------------------------------------
Write-Output ""
Write-Output "=== 3. judge replays against historical evidence ==="
Write-Output "evidence dir: $EvidenceDir"
if (-not (Test-Path $EvidenceDir)) {
    $fail++
    Write-Output "FAIL  evidence dir not found - the judge replay would be skipped, so the self-test cannot vouch for it"
}
$stress = Join-Path $PSScriptRoot "stress-next-213.ps1"

$baseState = Join-Path $EvidenceDir "ab-baseline-213-n80-state.txt"
$baseLog = Join-Path $EvidenceDir "ab-baseline-213-n80-logcat.txt"
if (Test-Path $baseState) {
    & $stress -Analyze -StateFile $baseState -LogFile $baseLog 2>&1 | Select-Object -Last 20 | Tee-Object -Variable baseOut
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        Write-Output "pass  baseline (un-fixed, OOM at 47) is judged FAIL - the judge can fail"
    } else {
        $fail++
        Write-Output "FAIL  baseline (un-fixed) was judged PASS - the judge is blind, do not trust it"
    }
} else {
    Write-Output "skip  baseline evidence not present ($baseState)"
}

$fixState = Join-Path $EvidenceDir "ab-fix-213-n200-part1-state.txt"
$fixLog = Join-Path $EvidenceDir "ab-fix-213-n200-part1-logcat.txt"
if (Test-Path $fixState) {
    $fixOut = & $stress -Analyze -StateFile $fixState -LogFile $fixLog 2>&1 | Out-String
    $exitCode = $LASTEXITCODE
    if ($exitCode -eq 0) {
        Write-Output "pass  fixed run (n200 part1) is judged PASS"
        $fixOut -split "`n" | Select-String "OVERALL" | ForEach-Object { Write-Output $_ }
    } else {
        $fail++
        Write-Output "FAIL  fixed run (n200 part1) was judged FAIL:"
        Write-Output $fixOut
    }
} else {
    Write-Output "skip  fixed evidence not present ($fixState)"
}

Write-Output ""
Write-Output "SELFTEST OVERALL: $(if ($fail -eq 0) { 'PASS' } else { 'FAIL' }) (failures=$fail)"
exit $(if ($fail -eq 0) { 0 } else { 1 })
