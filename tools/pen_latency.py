"""Run after drawing with diagnostics enabled and the studio still visible.
python tools/pen_latency.py -s emulator-5582
Pairs GL submissions with SurfaceFlinger ready/present fences heuristically.
Only the recent layer history is available. This cannot measure panel scanout.
"""
import argparse
import math
import re
import shlex
import subprocess


def correlate(submissions, fences):
    # Assign at most one frame to a sample. Reject ambiguous rows and pending fences.
    result = []
    last = -1
    for ready, present in sorted(set(fences)):
        if not 0 < ready <= present < 2**63 - 1:
            continue
        candidates = [(event, submit) for event, submit in submissions
                      if last < submit <= ready and ready - submit < 50_000_000]
        last = ready
        if len(candidates) == 1:
            event, submit = candidates[0]
            if 0 <= event <= submit and present - event < 1_000_000_000:
                result.append((present - event) / 1e6)
    return sorted(result)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", required=True)
    args = parser.parse_args()

    def adb(*cmd):
        return subprocess.check_output(["adb", "-s", args.serial, *cmd], text=True, errors="replace")

    layers = adb("shell", "dumpsys SurfaceFlinger --list").splitlines()
    layers = [s for s in layers if "app.painter" in s and "SurfaceView" in s]
    log = adb("logcat", "-d", "-s", "PaintFrame:D")
    samples = [(int(e) * 1_000_000, int(s)) for e, s in
               re.findall(r"eventMs=(\d+) submitNs=(\d+)", log)]
    for layer in layers:
        raw = adb("shell", "dumpsys SurfaceFlinger --latency " + shlex.quote(layer))
        rows = [line.split() for line in raw.splitlines() if re.fullmatch(r"\s*\d+\s+\d+\s+\d+\s*", line)]
        values = correlate(samples, [(int(r), int(p)) for _, p, r in rows])
        if values:
            print(layer, "estimated event-to-present ms", "n", len(values),
                  "p50", round(values[math.ceil(len(values) * .5) - 1], 2),
                  "p95", round(values[math.ceil(len(values) * .95) - 1], 2))
            return
    raise SystemExit("No usable presentation timestamps. Keep the canvas visible and enable diagnostics.")


if __name__ == "__main__":
    main()
