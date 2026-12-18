<#
.SYNOPSIS
    Runs every JVM unit test in the project and prints one pass/fail line per module.

.DESCRIPTION
    All nine modules ship unit tests, but CI (.github/workflows/unit_tests.yml) only runs six of
    them - milkdrop, preferences and theme are never exercised there. This runner covers every
    module that has a src/test source set, then reads the JUnit XML reports so the summary is
    based on test cases, not on Gradle's exit code.

    Task names differ: music has flavours, so it runs both testFossDebugUnitTest and
    testPlayDebugUnitTest (the latter holds SecurityTest); the rest use testDebugUnitTest.

    --no-configuration-cache is required: on AGP 9.4.1 the configuration cache cannot serialize
    the merge*UnitTestResources task when includeAndroidResources is on, and gradle.properties
    sets configuration-cache.problems=fail.

.EXAMPLE
    pwsh -File tools/regression/run-unit-tests.ps1
    pwsh -File tools/regression/run-unit-tests.ps1 -Module repository
    pwsh -File tools/regression/run-unit-tests.ps1 -Class "*ArtworkSamplingTest"   # targeted
#>
param(
    [string[]]$Module = @(),
    [string[]]$Class = @(),
    [string]$JavaHome = "",
    [switch]$FailFast
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$repoRoot = Get-RepoRoot
Set-Location $repoRoot

$Jdk = Resolve-Jdk -JavaHome $JavaHome
Write-Output "JAVA_HOME = $Jdk"

# Every module with a src/test source set. Music is the only one with flavours.
$allModules = @(
    [pscustomobject]@{ Name = "shared";      Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "core";        Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "repository";  Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "decorations"; Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "engine";      Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "preferences"; Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "theme";       Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "milkdrop";    Task = "testDebugUnitTest";      Flavour = $false },
    [pscustomobject]@{ Name = "music";       Task = "testFossDebugUnitTest";  Flavour = $true },
    [pscustomobject]@{ Name = "music";       Task = "testPlayDebugUnitTest";  Flavour = $true }
) | Where-Object {
    # Play tests live in src/testPlay, not src/test, so allow either source set.
    $hasUnit = Test-Path (Join-Path $repoRoot "$($_.Name)/src/test")
    $hasPlay = $_.Task -like "*Play*" -and (Test-Path (Join-Path $repoRoot "$($_.Name)/src/testPlay"))
    $hasUnit -or $hasPlay
}

$selected = if ($Module.Count -gt 0) {
    $allModules | Where-Object { $Module -contains $_.Name }
} else {
    $allModules
}
if (-not $selected) { throw "No matching module with unit tests. Known: $(($allModules.Name) -join ', ')" }

$tasks = @()
foreach ($m in $selected) {
    $tasks += ":$($m.Name):$($m.Task)"
    if ($Class.Count -gt 0) {
        foreach ($c in $Class) { $tasks += "--tests"; $tasks += $c }
    }
}

# Display label: show the flavour for music so two rows are not both just "music".
foreach ($m in $selected) {
    $label = if ($m.Flavour) {
        if ($m.Task -like "*Play*") { "music/play" } else { "music/foss" }
    } else { $m.Name }
    $m | Add-Member -NotePropertyName Label -NotePropertyValue $label -Force
}

Write-Output ""
Write-Output "=== unit tests: $($selected.Label -join ', ') ==="
$sw = [System.Diagnostics.Stopwatch]::StartNew()
$gradleArgs = @($tasks) + @("--no-daemon", "--no-configuration-cache", "--console=plain")
if (-not $FailFast) { $gradleArgs += "--continue" }
& .\gradlew.bat @gradleArgs 2>&1 | Tee-Object -Variable gradleLog | Out-Null
$gradleExit = $LASTEXITCODE
$sw.Stop()

# Judge from the XML reports: Gradle's exit code alone does not say which module failed.
Write-Output ""
Write-Output "=== results ==="
$totalTests = 0; $totalFailed = 0; $totalSkipped = 0; $moduleFailures = 0
foreach ($m in $selected) {
    $dir = Join-Path $repoRoot "$($m.Name)/build/test-results"
    $xmls = @()
    if (Test-Path $dir) {
        $xmls = @(Get-ChildItem $dir -Recurse -Filter "TEST-*.xml" -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -match [regex]::Escape($m.Task) })
    }
    if ($xmls.Count -eq 0) {
        # A module with no report either has no tests in this variant or failed to build.
        $state = if ($gradleExit -ne 0) { "FAIL (no report - build or task error)" } else { "SKIP (no tests)" }
        if ($gradleExit -ne 0) { $moduleFailures++ }
        Write-Output ("{0,-12} {1}" -f $m.Label, $state)
        continue
    }
    $t = 0; $f = 0; $s = 0
    foreach ($x in $xmls) {
        $doc = [xml](Get-Content $x.FullName)
        $t += [int]$doc.testsuite.tests
        $f += [int]$doc.testsuite.failures + [int]$doc.testsuite.errors
        $s += [int]$doc.testsuite.skipped
    }
    $totalTests += $t; $totalFailed += $f; $totalSkipped += $s
    if ($f -gt 0) { $moduleFailures++ }
    Write-Output ("{0,-12} {1,3} tests  {2}  ({3} skipped)" -f $m.Label, $t, $(if ($f -eq 0) { "PASS" } else { "FAIL ($f)" }), $s)
}

Write-Output ""
$verdict = if ($moduleFailures -eq 0 -and $gradleExit -eq 0) { "PASS" } else { "FAIL" }
Write-Output ("UNIT OVERALL: {0}  ({1} tests, {2} failed, {3} skipped, {4:N0}s)" -f `
    $verdict, $totalTests, $totalFailed, $totalSkipped, $sw.Elapsed.TotalSeconds)
if ($verdict -ne "PASS") {
    Write-Output ""
    Write-Output "failing reports:"
    foreach ($m in $selected) {
        $dir = Join-Path $repoRoot "$($m.Name)/build/reports/tests"
        if (Test-Path $dir) { Write-Output "  $dir" }
    }
}
exit $(if ($verdict -eq "PASS") { 0 } else { 1 })
