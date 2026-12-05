<#
.SYNOPSIS
    Builds the installable test APKs from the current HEAD (L1 "build" half + installs for L2-L4).

.DESCRIPTION
    - release: foss release (R8 + resource shrink, arm64 only) via the repo's build-release.sh,
      which zipaligns and signs with the debug keystore. This is the production-like build for
      the L2 memory run.
    - debug  : foss debug. Carries the DIAG-224 counter (BuildConfig.DEBUG-gated), so the L3
      art-requests gate (plan §6.3) is only checkable with this build.

    Both variants are debug-signed with the same key, so `adb install -r` can switch between
    them without uninstalling (data and the 1564-item queue survive).

    build-release.sh is not tracked by this repository (it is listed in .git/info/exclude), so a
    fresh clone has no way to produce the release APK. That is a skip, not a failure: this script
    reports PARTIAL and lets the debug build continue instead of aborting the whole full profile.

    Exit codes: 0 = everything requested was built, 1 = a build that was attempted failed,
                2 = something requested was skipped (see the SKIP lines).

.EXAMPLE
    pwsh -File tools/regression/build-test-apks.ps1 -Variant both -OutDir dist/regression/apks
#>
param(
    [ValidateSet("release", "debug", "both")]
    [string]$Variant = "both",
    [string]$JavaHome = "",
    [string]$OutDir = "dist/regression/apks"
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$repoRoot = Get-RepoRoot
Set-Location $repoRoot

$Jdk = Resolve-Jdk -JavaHome $JavaHome
Write-Output "JAVA_HOME = $Jdk"
Initialize-BashEnvironment

if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }
$sha = (git rev-parse --short HEAD).Trim()

$built = @()
$skipped = @()

if ($Variant -in @("release", "both")) {
    Write-Output ""
    $releaseScript = Join-Path $repoRoot "build-release.sh"
    if (-not (Test-Path $releaseScript)) {
        # Not a build failure - the script simply is not part of the repository.
        $why = "build-release.sh is not present in this checkout"
        $skipped += "release APK: $why"
        Write-Output "SKIP  release APK - $why"
        Write-Output "      The canonical release build (R8 + zipalign + debug-key sign) lives in that"
        Write-Output "      script, and this repository does not track it (.git/info/exclude lists it)."
        Write-Output "      Restore the file to build the release APK; the debug APK still covers L3/L4."
    } else {
        Write-Output "=== foss release (build-release.sh: R8 + zipalign + debug-key sign) ==="
        bash build-release.sh 2>&1 | Tee-Object -Variable relLog | Out-Null
        if ($LASTEXITCODE -ne 0) {
            ($relLog -join "`n") | Set-Content (Join-Path $OutDir "build-release-fail.log")
            throw "release build failed (log: $(Join-Path $OutDir 'build-release-fail.log'))"
        }
        $src = "music/build/outputs/apk/foss/release/music-foss-release-signed.apk"
        $dst = Join-Path $OutDir ("felicity-regression-{0}-release.apk" -f $sha)
        Copy-Item $src $dst -Force
        $built += $dst
    }
}

if ($Variant -in @("debug", "both")) {
    Write-Output ""
    Write-Output "=== foss debug (DIAG-224 capable) ==="
    & .\gradlew.bat ":music:assembleFossDebug" --console=plain 2>&1 | Tee-Object -Variable dbgLog | Out-Null
    if ($LASTEXITCODE -ne 0) {
        ($dbgLog -join "`n") | Set-Content (Join-Path $OutDir "build-debug-fail.log")
        throw "debug build failed (log: $(Join-Path $OutDir 'build-debug-fail.log'))"
    }
    $src = "music/build/outputs/apk/foss/debug/music-foss-debug.apk"
    $dst = Join-Path $OutDir ("felicity-regression-{0}-debug.apk" -f $sha)
    Copy-Item $src $dst -Force
    $built += $dst
}

Write-Output ""
foreach ($apk in $built) {
    $h = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
    Write-Output ("{0}" -f $apk)
    Write-Output ("  sha256 {0}" -f $h)
    Write-Output ("  size   {0} MB" -f [math]::Round((Get-Item $apk).Length / 1MB, 1))
}
Write-Output ""
Write-Output "install with: adb install -r <apk>"

# The verdict word is what run-all.ps1 reads; the exit code mirrors it for direct use.
$verdict = if ($skipped.Count -gt 0) { "PARTIAL" } elseif ($built.Count -eq 0) { "SKIPPED" } else { "PASS" }
Write-Output ""
Write-Output ("B OVERALL: {0}  (built={1}, skipped={2})" -f $verdict, $built.Count, $skipped.Count)
foreach ($s in $skipped) { Write-Output "  skipped: $s" }
exit $(switch ($verdict) { "PASS" { 0 } "PARTIAL" { 2 } default { 2 } })
