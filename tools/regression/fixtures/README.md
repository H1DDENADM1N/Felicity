# fixtures

Trimmed historical evidence used by `selftest.ps1` to prove the L2 judge can still fail on a bad
run. Without these the self-test would either skip (false green) or reach into `dist/`, which is
gitignored and therefore absent on a fresh clone.

Both runs are real device runs from the #213 investigation on the reference device (OnePlus
PLR110, Android 16):

| file | run | expected verdict |
| --- | --- | --- |
| `ab-baseline-213-n80-*` | upstream build, 80 x NEXT @ 2500 ms | **FAIL** - OOM at track 47, process replaced (PID 18095 -> 25099) |
| `ab-fix-213-n200-part1-*` | fixed build, 100 x NEXT @ 2500 ms | **PASS** - one PID, no OOM, `DIAG sticky` on every track |

## How they were trimmed

The `-state.txt` files are the originals. The `-logcat.txt` files keep only the lines the judge
counts - `OutOfMemoryError`, `FATAL EXCEPTION`, `DIAG restore`, `DIAG fallback`, `DIAG sticky`,
`ExoPlayerImpl: Init`, `ExoPlayerImpl: Release`, `Primary decoder failed`,
`invalid/free'd bitmap` - because the full captures are 60-150 MB each:

```bash
grep -E "Primary decoder failed|DIAG fallback|DIAG restore|DIAG sticky|OutOfMemoryError|\
FATAL EXCEPTION|ExoPlayerImpl: Init|ExoPlayerImpl: Release|invalid/free'd bitmap" \
  <full logcat> > <fixture logcat>
```

The counts the judge reports are therefore unchanged (8 `OutOfMemoryError`, 1 `FATAL EXCEPTION`,
188 `ExoPlayerImpl: Init` on the baseline; 100 `DIAG sticky` on the fixed run), and both verdicts
match what the full captures produce.

To replay against the complete evidence instead, point the self-test at `dist/`:

```powershell
pwsh -File tools/regression/selftest.ps1 -EvidenceDir dist
```
