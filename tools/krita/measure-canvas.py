"""Measure Android presentation intervals for a repeatable stroke on a disposable canvas."""
import argparse
import math
import shlex
import statistics
import subprocess
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default=str(Path(__file__).resolve().parents[2] /
                                             ".tools/android-sdk/platform-tools/adb.exe"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="app.painter.krita.debug",
                        choices=("app.painter.krita", "app.painter.krita.preview",
                                 "app.painter.krita.debug", "app.painter.krita.preview.debug"))
    parser.add_argument("--label", required=True)
    parser.add_argument("--stroke", nargs=4, type=int, required=True)
    parser.add_argument("--duration", type=int, default=1200)
    args = parser.parse_args()

    def shell(command):
        return subprocess.check_output([args.adb, "-s", args.serial, "shell", command], text=True)

    # Some Android 15 builds wrap the actual name in RequestedLayerState{... parentId=...}.
    prefix = f"SurfaceView[{args.package}/"
    surfaces = []
    for row in shell("dumpsys SurfaceFlinger --list").splitlines():
        name = row.strip().removeprefix("RequestedLayerState{").split(" parentId=", 1)[0].rstrip("}")
        if name.startswith(prefix) and "(BLAST)" in name:
            surfaces.append(name)
    if len(surfaces) != 1:
        parser.error("Expected one active Krita canvas surface")
    surface = shlex.quote(surfaces[0])
    stroke = " ".join(map(str, args.stroke))
    samples = []
    for _ in range(3):
        shell(f"dumpsys SurfaceFlinger --latency-clear {surface}")
        shell(f"input swipe {stroke} {args.duration}; sleep 0.3")
        rows = shell(f"dumpsys SurfaceFlinger --latency {surface}").splitlines()[1:]
        times = sorted({int(row.split()[1]) for row in rows if len(row.split()) == 3
                        and 0 < int(row.split()[1]) < 2**63 - 1})
        samples.extend((b - a) / 1e6 for a, b in zip(times, times[1:]))
    if len(samples) < 10:
        parser.error("Insufficient presentation timestamps")
    samples.sort()
    p95 = samples[math.ceil(0.95 * len(samples)) - 1]
    memory = shell(f"dumpsys meminfo {args.package} | grep 'TOTAL PSS:'").strip()
    print(f"{args.label}: {len(samples)} intervals, median {statistics.median(samples):.2f} ms, "
          f"p95 {p95:.2f} ms, max {samples[-1]:.2f} ms. {memory}")


if __name__ == "__main__":
    main()
