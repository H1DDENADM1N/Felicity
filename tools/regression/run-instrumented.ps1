<#
.SYNOPSIS
    Runs the instrumented (on-device) tests of the modules that have real ones.

.DESCRIPTION
    Seven instrumented test classes carry assertions worth running; the nine
    ExampleInstrumentedTest files are the Android Studio template stub (they assert the package
    name and nothing else), so they are deliberately not run.

        music      MainActivitySmokeTest            5  launch / recreate / background / home fragment
                   PlayerDismissRegressionTest      2  #188 swipe-down must not leave a blank page
                   VolumeKnobInstrumentedTest       8  volume knob layout and hit area
                   AudioDatabaseMigrationTest       3  schema migration
        engine     NativeResamplerInstrumentedTest  5  resampler rate/gain/silence/lazy release
        shared     AlphabetIndexInstrumentedTest    9  alphabet index bar
        repository AudioParcelRoundTripTest         2  Audio Parcel read/write pair

    Gradle's connectedAndroidTest is not used: on AGP 9.4.1 the UTP runner reports "There were
    failing tests" even when every case passes, so its exit status cannot be trusted. Driving
    `adb shell am instrument` directly gives the real pass/fail result.

    The music module's run clears the app's preferences first (a stale crash record otherwise
    hijacks the launch), so the preferences are backed up and restored around it when the device
    is rooted.

.EXAMPLE
    pwsh -File tools/regression/run-instrumented.ps1
    pwsh -File tools/regression/run-instrumented.ps1 -Module shared
    pwsh -File tools/regression/run-instrumented.ps1 -Class "*VolumeKnob*"
#>
param(
    [ValidateSet("all", "music", "engine", "shared", "repository")]
    [string[]]$Module = @("all"),
    [string[]]$Class = @(),
    [string]$JavaHome = "",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$repoRoot = Get-RepoRoot
Set-Location $repoRoot

$Jdk = Resolve-Jdk -JavaHome $JavaHome
Write-Output "JAVA_HOME = $Jdk"
Initialize-BashEnvironment

$catalog = @(
    [pscustomobject]@{
        Name = "music"
        BuildTasks = @(":music:assembleFossDebug", ":music:assembleFossDebugAndroidTest")
        AppApk = "music/build/outputs/apk/foss/debug/music-foss-debug.apk"
        TestApk = "music/build/outputs/apk/androidTest/foss/debug/music-foss-debug-androidTest.apk"
        TestPackage = "app.simple.felicity.test"
        InstallsApp = $true
        Classes = @(
            "app.simple.felicity.MainActivitySmokeTest",
            "app.simple.felicity.PlayerDismissRegressionTest",
            "app.simple.felicity.VolumeKnobInstrumentedTest",
            "app.simple.felicity.database.AudioDatabaseMigrationTest"
        )
    },
    [pscustomobject]@{
        Name = "engine"
        BuildTasks = @(":engine:assembleDebugAndroidTest")
        AppApk = ""
        TestApk = "engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk"
        TestPackage = "app.simple.felicity.engine.test"
        InstallsApp = $false
        Classes = @("app.simple.felicity.engine.audio.NativeResamplerInstrumentedTest")
    },
    [pscustomobject]@{
        Name = "shared"
        BuildTasks = @(":shared:assembleDebugAndroidTest")
        AppApk = ""
        TestApk = "shared/build/outputs/apk/androidTest/debug/shared-debug-androidTest.apk"
        TestPackage = "app.simple.felicity.shared.test"
        InstallsApp = $false
        Classes = @("app.simple.felicity.shared.utils.AlphabetIndexInstrumentedTest")
    },
    [pscustomobject]@{
        Name = "repository"
        BuildTasks = @(":repository:assembleDebugAndroidTest")
        AppApk = ""
        TestApk = "repository/build/outputs/apk/androidTest/debug/repository-debug-androidTest.apk"
        TestPackage = "app.simple.felicity.repository.test"
        InstallsApp = $false
        Classes = @("app.simple.felicity.repository.models.AudioParcelRoundTripTest")
    }
)

$selected = if ($Module -contains "all") { $catalog } else { $catalog | Where-Object { $Module -contains $_.Name } }

Test-AdbDevice | Out-Null
$outDir = Join-Path (Get-RepoRoot) "dist/regression/instrumented"
if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }

$abi = (adb shell getprop ro.product.cpu.abi 2>&1 | Out-String).Trim()
$initScript = switch ($abi) {
    "arm64-v8a" { ".github/init-scripts/abi-arm64-v8a.gradle" }
    "x86_64" { ".github/init-scripts/abi-x86_64.gradle" }
    default { throw "Unsupported device ABI: $abi (foss builds ship arm64-v8a and x86_64 only)." }
}

$screenT = Set-ScreenAwake
$results = @()
try {
    foreach ($m in $selected) {
        Write-Output ""
        Write-Output "================================================================"
        Write-Output "== $($m.Name)"
        Write-Output "================================================================"

        if (-not $SkipBuild) {
            & .\gradlew.bat @($m.BuildTasks) --init-script $initScript --no-configuration-cache -q
            if ($LASTEXITCODE -ne 0) {
                $results += [pscustomobject]@{ Module = $m.Name; Verdict = "FAIL"; Detail = "build failed"; Tests = 0 }
                continue
            }
        }

        $prefsDir = Join-Path $outDir "$($m.Name)-prefs"
        $backedUp = $false
        if ($m.InstallsApp) {
            # Back up first: the run deletes the crash record and, with it, the library setup.
            try {
                Backup-AppPrefs -DestDir $prefsDir
                $backedUp = Test-Path (Join-Path $prefsDir "Preferences-backup.xml")
            } catch { $backedUp = $false }

            adb install -r -t -g $m.AppApk | Out-Null
            adb shell am force-stop app.simple.felicity | Out-Null
            adb shell run-as app.simple.felicity rm -f shared_prefs/Preferences.xml shared_prefs/Preferences.xml.bak 2>$null | Out-Null
        }
        adb install -r -t -g $m.TestApk | Out-Null

        $classArg = if ($Class.Count -gt 0) { $Class -join "," } else { $m.Classes -join "," }
        $out = (adb shell am instrument -w -r -e class $classArg "$($m.TestPackage)/androidx.test.runner.AndroidJUnitRunner" 2>&1 | Out-String)
        $out | Set-Content (Join-Path $outDir "$($m.Name)-instrumented.txt")

        $ok = [regex]::Match($out, 'OK \((\d+) tests?\)')
        $ran = [regex]::Match($out, 'Tests run: (\d+),\s+Failures: (\d+)')
        if ($ok.Success) {
            $results += [pscustomobject]@{ Module = $m.Name; Verdict = "PASS"; Detail = "$($ok.Groups[1].Value) tests"; Tests = [int]$ok.Groups[1].Value }
            Write-Output "OK ($($ok.Groups[1].Value) tests)"
        } else {
            $detail = if ($ran.Success) { "$($ran.Groups[2].Value) of $($ran.Groups[1].Value) failed" } else { "no instrumentation result" }
            $results += [pscustomobject]@{ Module = $m.Name; Verdict = "FAIL"; Detail = $detail; Tests = 0 }
            Write-Output "FAILED: $detail"
            ($out -split "`r?`n" | Select-String -Pattern "junit.framework|AssertionError|^FAILURES|^OK \(" -Context 0,2) |
                ForEach-Object { Write-Output $_ }
        }

        if ($backedUp) {
            try { Restore-AppPrefs -SrcDir $prefsDir } catch { Write-Output "WARNING: preferences not restored: $($_.Exception.Message)" }
        }
    }
}
finally {
    Restore-Screen $screenT
}

Write-Output ""
Write-Output "=== instrumented summary ==="
$fail = 0
foreach ($r in $results) {
    if ($r.Verdict -eq "FAIL") { $fail++ }
    Write-Output ("{0,-10} {1,-5} {2}" -f $r.Module, $r.Verdict, $r.Detail)
}
Write-Output ("INSTRUMENTED OVERALL: {0}" -f $(if ($fail -eq 0) { "PASS" } else { "FAIL" }))
exit $(if ($fail -eq 0) { 0 } else { 1 })
