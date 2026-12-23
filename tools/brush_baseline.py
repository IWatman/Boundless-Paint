"""Summarize BrushCoverageTest logcat JSON and compare identical cases across builds."""
import argparse
import json
from pathlib import Path
from statistics import median


def load(path):
    data = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        row = json.loads(line)
        key = (row["id"], row["mode"])
        if key in data or not row["changed"]:
            raise ValueError(f"duplicate or empty case {key}")
        data[key] = row
    if len({key[0] for key in data}) != 91 or len(data) != 92:
        raise ValueError("expected 91 presets plus one extra smudge case")
    return data


def cost(row):
    return sum(row[key] for key in ("begin_ns", "add_ns", "end_ns")) / 1e6


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    parser.add_argument("--baseline", type=Path)
    args = parser.parse_args()
    data = load(args.run)
    print(f"{len(data)} cases, median engine time {median(map(cost, data.values())):.3f} ms")
    for field in ("jvm", "native"):
        high = max(row[f"{field}_{phase}_bytes"] for phase in ("before", "after") for row in data.values())
        print(f"Highest sampled {field} heap {high / 1048576:.1f} MiB")
    for key in sorted(data, key=lambda k: cost(data[k]), reverse=True)[:5]:
        print(*key, f"{cost(data[key]):.3f} ms")
    if args.baseline:
        old = load(args.baseline)
        if old.keys() != data.keys():
            raise ValueError("different cases")
        changes = [k for k in data if any(data[k][f] != old[k][f]
                   for f in ("canvas", "size", "changed", "checksum"))]
        if changes:
            raise SystemExit(f"Review changed output or inputs: {changes}")
        print("All fingerprints match")


if __name__ == "__main__":
    main()
