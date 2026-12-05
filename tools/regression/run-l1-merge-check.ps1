<#
.SYNOPSIS
    L1 - merge-order rehearsal + four-module Kotlin compile gate (plan §4).

.DESCRIPTION
    Replays the planned merge sequence on a throwaway worktree, without touching any PR:

        base f95fec00 -> #222 (origin/fix/213-sticky-ffmpeg-oom)
                      -> #223 (origin/fix/213-cover-art-decode)
                      -> #225 (origin/pr/fix-224-anr)   [expected: one conflict]

    #222 and #225 both add a constant to CrossfadePlayerManager.kt's companion object; the
    documented resolution keeps both lines:

        const val THREAD_JOIN_MS = 2000L              // #222
        const val RAPID_MANUAL_SKIP_WINDOW_MS = 600L  // #225

    The script resolves exactly that conflict automatically (any other conflict aborts with
    instructions), then compiles engine / music(foss) / decorations / shared Kotlin.

    Judgement (plan §4): the three merges produce no conflict except the known constant one,
    and all four modules compile.

.EXAMPLE
    pwsh -File tools/regression/run-l1-merge-check.ps1
    pwsh -File tools/regression/run-l1-merge-check.ps1 -OutDir dist/regression/l1 -KeepWorktree
#>
param(
    [string]$Worktree = "",
    [string]$OutDir = "dist/regression/l1",
    [string]$BaseSha = "f95fec00",
    [string]$Pr222Ref = "origin/fix/213-sticky-ffmpeg-oom",
    [string]$Pr223Ref = "origin/fix/213-cover-art-decode",
    [string]$Pr225Ref = "origin/pr/fix-224-anr",
    [string]$JavaHome = "",
    [switch]$KeepWorktree
)

$ErrorActionPreference = "Stop"
. (Join-Path (Join-Path $PSScriptRoot "lib") "common.ps1")

$repoRoot = Get-RepoRoot
Set-Location $repoRoot
if (-not $OutDir) { $OutDir = "dist/regression/l1" }
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }
# The worktree lives in TEMP, not under OutDir: its build tree is ~200 MB and the extra path
# depth pushes Gradle's generated files past MAX_PATH on Windows.
if (-not $Worktree) { $Worktree = Join-Path $env:TEMP "felicity-merge-check" }

$Jdk = Resolve-Jdk -JavaHome $JavaHome
Write-Output "JAVA_HOME = $Jdk"

$steps = @()
$fail = $false

# --- preflight ------------------------------------------------------------------------------------
# This layer replays one specific historical merge order, pinned to a base commit and three PR
# branches. Once those PRs are merged and their branches deleted, the refs disappear and the
# rehearsal has nothing left to replay. That is a skip, not a regression: emitting FAIL on every
# full run would train everyone to ignore L1.
$missingRefs = @()
foreach ($ref in @($BaseSha, $Pr222Ref, $Pr223Ref, $Pr225Ref)) {
    $null = git rev-parse --verify --quiet "$ref^{commit}" 2>$null
    if ($LASTEXITCODE -ne 0) { $missingRefs += $ref }
}
if ($missingRefs.Count -gt 0) {
    Write-Output "=== L1 preflight ==="
    foreach ($m in $missingRefs) { Write-Output "  missing ref: $m" }
    Write-Output ""
    Write-Output "SKIP  the merge rehearsal is pinned to refs that do not exist in this clone:"
    Write-Output "      $($missingRefs -join ', ')"
    Write-Output "      Nothing to rehearse once the PR branches are merged and deleted. The compile gate"
    Write-Output "      this layer also runs is already covered by the U layer (which compiles every module"
    Write-Output "      as a side effect of running its tests)."
    Write-Output "      To replay a different sequence, pass -BaseSha / -Pr222Ref / -Pr223Ref / -Pr225Ref."
    $skipLines = @("L1 OVERALL: SKIPPED  (missing refs: $($missingRefs -join ', '))")
    $skipLines | Set-Content -Path (Join-Path $OutDir "l1-merge-check.txt")
    $skipLines | ForEach-Object { Write-Output $_ }
    exit 0
}

# The rehearsal makes throwaway merge commits, so it must not depend on the machine having a git
# identity configured (a fresh CI clone has none). Pass one explicitly to every commit-producing
# call instead of mutating the user's config.
$gitIdent = @("-c", "user.name=felicity-regression", "-c", "user.email=regression@localhost")

function Resolve-ConstantConflict {
    # Merge both sides of a conflict hunk, but only the documented one.
    param([string]$Path)
    $text = Get-Content $Path -Raw
    $pattern = '(?s)<<<<<<< HEAD\r?\n(.*?)\r?\n=======\r?\n(.*?)\r?\n>>>>>>> [^\r\n]*'
    $resolved = [regex]::Replace($text, $pattern, {
        param($m)
        $ours = $m.Groups[1].Value
        $theirs = $m.Groups[2].Value
        if ($ours -match 'THREAD_JOIN_MS' -and $theirs -match 'RAPID_MANUAL_SKIP_WINDOW_MS') {
            # Keep both constants; drop a duplicated blank line seam.
            return ($ours.TrimEnd() + "`r`n" + $theirs.TrimStart())
        }
        throw ("Unexpected conflict hunk in {0}:`n{1}" -f $Path, $m.Value)
    })
    if ($resolved -match '<<<<<<<|>>>>>>>') {
        throw "Unresolved conflict markers remain in $Path"
    }
    Set-Content -Path $Path -Value $resolved -NoNewline
}

function Remove-WorktreeDir {
    # Build outputs inside a worktree blow past MAX_PATH, and `git worktree remove` then fails with
    # "Filename too long" while leaving the registration gone - the directory has to be deleted
    # through the \\?\ prefix or it blocks the next run.
    param([string]$Path)
    if (-not (Test-Path $Path)) { return }
    git -c core.longpaths=true worktree remove --force $Path 2>$null
    if (-not (Test-Path $Path)) { return }
    $progress = $ProgressPreference
    $ProgressPreference = "SilentlyContinue"
    try { Remove-Item -LiteralPath "\\?\$([System.IO.Path]::GetFullPath($Path))" -Recurse -Force -ErrorAction Stop }
    catch { Write-Output "WARNING: could not fully delete $Path : $($_.Exception.Message)" }
    finally { $ProgressPreference = $progress }
}

# --- clean slate ---------------------------------------------------------------------------------
# A killed run leaves its worktree registered; without a prune the next `worktree add` on the same
# path fails. The merges run on a detached HEAD on purpose - a named branch would collide with a
# worktree another (or an interrupted) run still holds.
git worktree prune
Remove-WorktreeDir $Worktree
if (Test-Path $Worktree) { throw "Worktree $Worktree still exists after removal - close editors using it." }

Write-Output "=== merge rehearsal ($BaseSha <- #222 <- #223 <- #225) ==="
git worktree add --detach $Worktree $BaseSha 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw "worktree add failed" }

# local.properties is gitignored, so a fresh worktree has no SDK location and Gradle aborts at
# configuration time ("SDK location not found"). Carry the repo's copy across.
$localProps = Join-Path $repoRoot "local.properties"
$worktreeProps = Join-Path $Worktree "local.properties"
if ((Test-Path $localProps) -and -not (Test-Path $worktreeProps)) {
    Copy-Item $localProps $worktreeProps -Force
    Write-Output "copied local.properties into the worktree (SDK location)"
} elseif (-not (Test-Path $worktreeProps) -and $env:ANDROID_HOME) {
    "sdk.dir=$($env:ANDROID_HOME -replace '\\', '/')" | Set-Content $worktreeProps
    Write-Output "wrote local.properties from ANDROID_HOME"
}

try {
    Push-Location $Worktree
    # Detached HEAD: the merge commits are throwaway and a branch name would be a shared resource
    # between concurrent or interrupted runs.
    if ((git rev-parse --abbrev-ref HEAD).Trim() -ne "HEAD") { throw "worktree is not detached" }

    foreach ($stage in @(
        @{ Name = "#222 ($Pr222Ref)"; Ref = $Pr222Ref; ExpectConflict = $false },
        @{ Name = "#223 ($Pr223Ref)"; Ref = $Pr223Ref; ExpectConflict = $false },
        @{ Name = "#225 ($Pr225Ref)"; Ref = $Pr225Ref; ExpectConflict = $true }
    )) {
        Write-Output "--- merging $($stage.Name)"
        $mergeOut = (& git @gitIdent merge --no-edit $stage.Ref 2>&1 | Out-String)
        $mergeExit = $LASTEXITCODE   # capture before any other git call overwrites it
        $conflicted = @(git diff --name-only --diff-filter=U | ForEach-Object { $_ })
        if ($mergeExit -ne 0 -and $conflicted.Count -eq 0) {
            $steps += "FAIL  merge $($stage.Name): non-merge-conflict failure"
            Write-Output $mergeOut
            $fail = $true
            break
        }
        if ($conflicted.Count -eq 0) {
            if ($stage.ExpectConflict) {
                $steps += "WARN  merge $($stage.Name): merged clean, conflict was expected (plan says keep both constants)"
            } else {
                $steps += "PASS  merge $($stage.Name): clean"
            }
            continue
        }

        if (-not $stage.ExpectConflict) {
            $steps += "FAIL  merge $($stage.Name): unexpected conflict in $($conflicted -join ', ')"
            $fail = $true
            break
        }

        $expected = "CrossfadePlayerManager.kt"
        if ($conflicted.Count -ne 1 -or ($conflicted[0] -notlike "*$expected")) {
            $steps += "FAIL  merge $($stage.Name): conflicts outside the expected file: $($conflicted -join ', ')"
            $fail = $true
            break
        }

        $file = Join-Path $Worktree $conflicted[0]
        Resolve-ConstantConflict -Path $file
        git add $conflicted[0] | Out-Null
        & git @gitIdent commit --no-edit | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "commit after conflict resolution failed" }

        $both = (Get-Content $file -Raw) -match 'THREAD_JOIN_MS' -and (Get-Content $file -Raw) -match 'RAPID_MANUAL_SKIP_WINDOW_MS'
        if (-not $both) {
            $steps += "FAIL  merge $($stage.Name): resolution lost one of the two constants"
            $fail = $true
            break
        }
        $steps += "PASS  merge $($stage.Name): resolved the documented companion-object conflict (both constants kept)"
    }

    if (-not $fail) {
        # --- compile gate -----------------------------------------------------------------------------
        Write-Output ""
        Write-Output "=== compile gate (4 modules) ==="
        & .\gradlew.bat `
            ":engine:compileDebugKotlin" `
            ":music:compileFossDebugKotlin" `
            ":decorations:compileDebugKotlin" `
            ":shared:compileDebugKotlin" `
            --console=plain 2>&1 | Tee-Object -Variable compileLog | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $steps += "PASS  compile engine/music(foss)/decorations/shared Kotlin"
        } else {
            $steps += "FAIL  compile (exit $LASTEXITCODE) - see merge-check-compile.log"
            ($compileLog -join "`n") | Set-Content -Path (Join-Path $OutDir "merge-check-compile.log")
            $fail = $true
        }
    }
}
finally {
    Pop-Location
    if (-not $KeepWorktree) {
        Remove-WorktreeDir $Worktree
        Write-Output "worktree removed (use -KeepWorktree to keep it)"
    } else {
        Write-Output "worktree kept at $Worktree"
    }
}

Write-Output ""
Write-Output "=== L1 verdict ==="
$steps += ("L1 OVERALL: {0}" -f $(if ($fail) { "FAIL" } else { "PASS" }))
$steps | ForEach-Object { Write-Output $_ }
$steps | Set-Content -Path (Join-Path $OutDir "l1-merge-check.txt")
exit $(if ($fail) { 1 } else { 0 })
