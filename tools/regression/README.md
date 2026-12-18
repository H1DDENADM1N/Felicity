# tools/regression

The project's regression suite. One entry point, two profiles, everything needed in this folder.

```powershell
pwsh -File tools/regression/run-all.ps1                 # quick (default): ~2 min
pwsh -File tools/regression/run-all.ps1 -Profile full   # + merge rehearsal and the long device runs
```

Nothing here reads from `dist/` (gitignored): the historical evidence the self-test replays ships
in `fixtures/`. Evidence is *written* to `dist/regression/<RunId>/`.

## What is tested

**JVM unit tests - 406 cases, 9 modules.** Every module that has a `src/test` source set is run,
including the three CI never touches (`theme`, `milkdrop`, `preferences`). Music has two flavours and the runner/CI execute both: `testFossDebugUnitTest` covers the 57
common `src/test` cases, and `testPlayDebugUnitTest` runs those same 57 plus the 4 in `src/testPlay`
(so its task total is 61 — the 4 flavour-only cases are the ones counted in the 406 below).
Nine of the 406 are the Android Studio `assertEquals(4, 2 + 2)` template stubs, one per module, so
the count that carries real assertions is **397**. The upstream sync `9447cb1c` added the engine
state-machine/service tests, the repository Audio Parcel round-trip, and the Play `SecurityTest`.

| module | tests | module | tests |
| --- | --- | --- | --- |
| shared | 31 | preferences | 7 |
| core | 18 | theme | 1 |
| repository | 163 | milkdrop | 1 |
| decorations | 62 | music/foss | 57 |
| engine | 62 | music/play (flavour-only) | 4 |

`theme` and `milkdrop` have nothing but the stub - treat their 1 as 0 when reasoning about coverage.

**Instrumented tests - 34 cases, 7 classes.** Nine further `ExampleInstrumentedTest` files exist
(one per module); they are the Android Studio template stub asserting only the package name, so
they are deliberately not run - they cannot catch a regression.

| module | class | cases | covers |
| --- | --- | --- | --- |
| music | `MainActivitySmokeTest` | 5 | launch, recreate, background/foreground, home fragment survives |
| music | `PlayerDismissRegressionTest` | 2 | #188 swipe-down must not leave a blank page |
| music | `VolumeKnobInstrumentedTest` | 8 | volume knob layout and hit area |
| music | `AudioDatabaseMigrationTest` | 3 | schema migration |
| repository | `AudioParcelRoundTripTest` | 2 | Audio Parcel read/write pair (added by upstream `9447cb1c`) |
| engine | `NativeResamplerInstrumentedTest` | 5 | resampler rate/gain/silence/lazy release |
| shared | `AlphabetIndexInstrumentedTest` | 9 | alphabet index bar |

**Coverage - measured, not inferred (`-Coverage`).** Kover is applied in `common.gradle`;
`coverage.ps1` runs it and reports line/branch per module. There is deliberately no threshold - a
number nobody agreed on gets ignored or blocks work for the wrong reason. The baseline when this
was added: **5.6% line / 3.7% branch** over 76,330 executable lines, dominated by UI code that no
host-side test can reach. Read it per class, not in aggregate: `LrcParser` 98%, `PcmEndian` 96%,
`AiffExtractor` 60%, `MusicHttpServer` 44%, `FelicityPlayerService` 0%.

**Issue reproductions (full profile only).** Long, device-only, and specific to two fixes:

| layer | what | cost |
| --- | --- | --- |
| L1 | merge rehearsal `f95fec00 <- #222 <- #223 <- #225` + 4-module compile | ~4 min |
| L2 | #213 OOM: 3 x 200 NEXT @2500 ms, heap + tombstone verdicts | ~45 min |
| L3 | #224 ANR: 3 x 300 NEXT @200 ms, ANR/advance/PID gates | ~10 min |
| L4 | behaviour checklist (11 items, 7 need ears/eyes) | ~5 min |

## Profiles

| profile | layers | cost |
| --- | --- | --- |
| `quick` (default) | S0 harness self-test, U unit, I instrumented | ~2 min |
| `full` | quick + L1, B build, L2, L3, L4 | ~1 h |
| `-Coverage` | adds C (Kover line/branch coverage) to either profile | +1 x U |

The split is deliberate: U and I are deterministic and cheap and cover ordinary work. L2/L3 are
hour-long reproductions of #213/#224 and only mean something when you are touching those code
paths or cutting a release.

## Layout

```
tools/regression/
  run-all.ps1              entry point; -Profile quick|full, -ReportOnly
  selftest.ps1             S0: offline self-test of the harness itself (no device)
  run-unit-tests.ps1       U: JVM tests for every module, judged from the JUnit XML
  run-instrumented.ps1     I: on-device tests via `adb shell am instrument`
  coverage.ps1             C: Kover line/branch coverage per module (opt-in via -Coverage)
  run-l1-merge-check.ps1   L1: merge-order rehearsal + compile gate
  build-test-apks.ps1      B: release + debug APKs from HEAD (debug-signed)
  run-l2-stress.ps1        L2: orchestrates the #213 rounds
  stress-next-213.ps1      L2: the #213 runner and judge (also -Analyze)
  run-l3-anr.ps1           L3: orchestrates the #224 rounds
  anr-repro.ps1            L3: presses, tracks reached, memory, ANR count
  anr-collect.ps1          L3: pulls /data/anr traces + am_anr events (needs root)
  anr-summarize.py         L3: ANR stack histogram + GC-wait verdict
  l4-behavior.ps1          L4: "fixing A must not break B" checklist
  lib/common.ps1           adb plumbing, cold start, JDK lookup, prefs backup, verdicts
  fixtures/                trimmed historical evidence for the self-test
```

## Prerequisites

- PowerShell 7, a JDK 17+ (probed from `-JavaHome`, `JAVA_HOME`, `~/.jdks`, Android Studio's JBR,
  then `PATH`), Python 3, `adb` on `PATH`.
- A device in `device` state for I/L2/L3/L4. `adb root` is needed for L2 tombstones, L3 ANR traces
  and the preference backup/restore. Mini-player tap coordinates default to the reference device
  (OnePlus PLR110, 1272x2800).
- A configured library in the app for L2/L3/L4: playback must reach `PLAYING`.

## Judging

Every layer ends with `<LAYER> OVERALL: PASS|FAIL|PARTIAL|SKIPPED`, and that word - not the exit
code - decides its row in `REPORT.md`. `run-all.ps1` exits 0 for PASS, 2 for PARTIAL, 1 for FAIL.

- **PASS** ran and verified everything the layer claims to cover.
- **FAIL** ran and found a regression.
- **PARTIAL** ran, but part of it was never exercised. Unattended L4 is always PARTIAL: it drives
  the four automatable items and marks the six that need ears/eyes SKIPPED. A release APK that
  could not be built is PARTIAL too. Calling either of those PASS would certify something nobody
  looked at.
- **SKIPPED** could not run at all - the pinned refs are gone (L1), or a `-Skip*` switch was used.

Layer specifics:

- **U** reads the JUnit XML (`build/test-results/**/TEST-*.xml`), not Gradle's exit code, so a
  module that fails to build is distinguished from one with no tests.
- **I** uses `adb shell am instrument` directly. Gradle's `connectedAndroidTest` is avoided on
  purpose: on AGP 9.4.1 the UTP runner reports "There were failing tests" even when every case
  passes, so its exit status cannot be trusted.
- **B** builds the release APK through `build-release.sh`. That script is **not tracked by this
  repository** (it is in `.git/info/exclude`), so a fresh clone gets `SKIP release APK` and a
  PARTIAL verdict instead of an aborted run. The debug APK still covers L3/L4; L2 needs a release
  build, so it will run against whatever is installed and say so.
- **S0** proves the harness itself still works: every `.ps1` parses, `anr-summarize.py` compiles,
  the L3 console parser handles both an all-pass and a gate-fail console, and the L2 judge is
  replayed against `fixtures/` - the un-fixed baseline must be judged **FAIL** and the fixed run
  **PASS**. A judge that cannot fail on old evidence proves nothing.
- **L1** is pinned to `f95fec00` plus three PR branches. Once those branches are merged and
  deleted the preflight finds the refs missing and reports SKIPPED rather than failing every full
  run; the compile gate it also runs is already covered by U.
- **L2** hard gates per round: stable PID, 0 `OutOfMemoryError`, 0 `FATAL EXCEPTION`,
  `DIAG restore == 0`, `DIAG fallback <= 1`, native growth <= 60 MB, Java heap peak <= 350 MB, no
  new app tombstone. PSS sawtooth and the 196 MB native peak are SOFT warnings.
- **L3** hard gates per round: `ANR = 0`, same PID, and a track-advance gate (the presses must
  actually have moved the queue, otherwise the run measured nothing). `VmHWM <= 800 MB` is the
  stretch goal, never a gate.
- **L4** unattended runs mark the seven human items SKIPPED and the layer PARTIAL, never PASS.

## Notes

- `run-instrumented.ps1` and the L4/L5 paths clear the app's preferences (a stale crash record
  otherwise hijacks the launch, and the launch tests then time out). Preferences are backed up and
  restored around it when the device is rooted; a manual run of the music module leaves the app at
  the setup screen if the restore is skipped.
- Keep the screen awake - a locked device stops the player and media keys stop being forwarded.
  Every layer does this itself and restores the timeout on exit.
- `anr-repro.ps1` reports tracks reached, not presses. With crossfade on a burst of presses can
  legitimately move the queue once; a "300 presses, 1 track" run is reported as an invalid
  comparison instead of a pass.
- The `full` profile calls the repo's `build-release.sh` for the release APK (R8 + zipalign +
  debug-key signing). That is the canonical release build; duplicating its signing logic here
  would create a second source of truth. **The script itself is not tracked** (`.git/info/exclude`
  lists it), so a fresh clone skips the release APK and reports B as PARTIAL - restore the file
  before a release run.
- `shared`'s `StringResourceParityTest` reads `src/main/res/values*/` off disk and fails when a locale
  defines a string key the default set does not. That is lint's `ExtraTranslation`, which is an error
  severity but runs in no CI job; the upstream sync `abbc56cb` left 20 of them behind by deleting
  `volume_knob_position` from `values/` and only from there.
- `-ReportOnly` rebuilds `REPORT.md` from the evidence already on disk (no device, no build), so
  fixing one layer does not force a repeat of the others. It parses the same `OVERALL:` lines as a
  live run, so the rebuilt report cannot disagree with the evidence.
