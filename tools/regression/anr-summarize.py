#!/usr/bin/env python3
"""Summarise Android ANR traces into a stack histogram.

For every ANR trace in the given folders it prints the subject and the top frames of the app's
main thread, and marks whether that thread was blocked waiting for a garbage collection.
Traces are accepted both as `anr_<pid>_<timestamp>` (what `anr-collect.ps1` pulls) and as
`anr_*.txt` (older manual captures); `am_anr-events.txt` is an event log and is ignored.

That last part is the point. For heap-pressure issues like
https://github.com/Hamza417/Felicity/issues/224 a process that is simply out of heap shows a
*different* top frame in every capture (whoever allocates next stalls); a single slow call
shows the same frame in all of them. So the script ends with a verdict, not just a listing.

Usage:
    python anr-summarize.py dist/anr
    python anr-summarize.py dist/anr-200ms dist/anr-800ms --frames 8
    python anr-summarize.py dist/anr --summary-only
"""
import argparse
import glob
import os
import re

MAIN_THREAD = re.compile(r'^"main" prio=.*?\n((?:\s+[^\n]*\n)+)', re.M)
GC_WAIT = "WaitForGcToComplete"


def frames_of_main_thread(text):
    match = MAIN_THREAD.search(text)
    if not match:
        return []
    return [line.strip() for line in match.group(1).splitlines() if line.strip().startswith("at ")]


def subject_of(text):
    first = text.splitlines()[0] if text else ""
    return first.replace("Subject: ", "").strip()


def top_of(frame):
    """`at a.b.C.m(C.java:1)` -> `a.b.C.m`; `at a.b.C.m(Native method)` -> `a.b.C.m`."""
    name = frame[3:].strip()
    return name.split("(")[0].strip()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directories", nargs="+", help="folders with anr trace files")
    parser.add_argument("--frames", type=int, default=5, help="how many top frames to print")
    parser.add_argument("--summary-only", action="store_true",
                        help="skip the per-trace listing and print the histogram only")
    args = parser.parse_args()

    paths = []
    for directory in args.directories:
        # anr-collect.ps1 pulls traces as `anr_<pid>_<timestamp>` with no extension, while old
        # manual captures used `anr_*.txt`. Accept both; ignore `am_anr-events.txt` (an event
        # log, not a trace) and the script itself if someone points this at dist/.
        found = sorted(
            p for p in glob.glob(os.path.join(directory, "anr*"))
            if os.path.isfile(p) and (p.endswith(".txt") or os.path.splitext(p)[1] == "")
        )
        if not found:
            print(f"warning: no ANR traces in {directory}")
        paths.extend(found)

    if not paths:
        raise SystemExit("no ANR traces found")

    wait_count = 0
    tops = {}

    for path in paths:
        with open(path, encoding="utf-8", errors="replace") as handle:
            text = handle.read()

        frames = frames_of_main_thread(text)
        gc_wait = any(GC_WAIT in line for line in text.splitlines())
        wait_count += 1 if gc_wait else 0

        if not args.summary_only:
            print("=" * 100)
            print(f"{os.path.relpath(path)}")
            print(f"  subject : {subject_of(text)[:160]}")
            print(f"  gc wait : {'yes' if gc_wait else 'no'}")
            if frames:
                for frame in frames[: args.frames]:
                    print(f"    {frame}")
            else:
                print("    (no main thread block found)")
        elif frames:
            pass

        if frames:
            name = top_of(frames[0])
            tops[name] = tops.get(name, 0) + 1

    print("=" * 100)
    ratio = wait_count / len(paths)
    print(f"traces: {len(paths)}   blocked in GC: {wait_count} ({ratio:.0%})")
    print("main-thread tops:")
    for name, count in sorted(tops.items(), key=lambda item: (-item[1], item[0])):
        share = count / len(paths)
        print(f"  {count:3d}  {share:5.0%}  {name}")

    print("-" * 100)
    if ratio >= 0.8 and len(tops) >= 4:
        print("verdict: heap-at-limit signature - the main thread stalls inside allocation and the")
        print("         top frame moves between captures. Look for what fills the heap (bitmaps,")
        print("         caches, per-track state), not for one slow function.")
    elif ratio < 0.5:
        print("verdict: main thread is blocked on something other than a GC wait - read the top")
        print("         frames of the non-GC traces; this is a hang/lock, not heap pressure.")
    else:
        print("verdict: mixed - both GC waits and real blocking are present; split the histogram")
        print("         by subject before drawing a conclusion.")


if __name__ == "__main__":
    main()
