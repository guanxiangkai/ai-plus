"""核对两版配对数据后输出各指标跨进程中位数。"""
import argparse
import csv
from collections import defaultdict
from math import isclose, isfinite
from statistics import median
import sys

from run import CASES, HEADER


def summarize(rows, base, head, forks, threads, cases):
    if base == head or forks < 1:
        raise ValueError("expected two distinct revisions and positive forks")
    expected = {(case, t, rev, i) for case in cases for t in threads
                for rev in (base, head) for i in range(1, forks + 1)}
    metrics = ("ops_s", "p50_ns", "p95_ns", "p99_ns", "peak_kib", "live_bytes",
               "loads", "gc_count", "gc_ms")
    grouped = defaultdict(list)
    if rows.fieldnames != HEADER.split(","):
        raise ValueError("invalid header")
    for line in rows:
        case, t, rev = line["case"], int(line["threads"]), line["revision"]
        key = (case, t, rev, int(line["fork"]))
        if key not in expected:
            raise ValueError(f"unexpected or duplicate observation {key}")
        expected.remove(key)
        data = {m: float(line[m]) for m in metrics}
        n, duration = int(line["operations"]), int(line["elapsed_ns"])
        keys = 1 if case == "dict-wave" else (8192 if case.endswith("-wide") else 32)
        if (any(not isfinite(v) or v < 0 for v in data.values()) or
                not 0 < data["p50_ns"] <= data["p95_ns"] <= data["p99_ns"] or
                min(n, duration, data["peak_kib"], data["live_bytes"]) <= 0 or
                int(line["keys"]) != keys or
                not isclose(n * 1e9 / duration, data["ops_s"], abs_tol=0.006)):
            raise ValueError(f"invalid observation {key}")
        if case.startswith("dict-"):
            if data["loads"] > n:
                raise ValueError(f"invalid loads {key}")
            data["loads_per_1000_ops"] = 1000 * data["loads"] / n
        if case == "dict-wave":
            if n % t or not n // t <= data["loads"] <= n:
                raise ValueError(f"invalid wave {key}")
            data["loads"] /= n // t
            data["ms_per_wave"] = duration / (n // t) / 1e6
        grouped[case, t, rev].append(data)
    if expected:
        raise ValueError(f"{len(expected)} missing observations")
    output = csv.writer(sys.stdout)
    output.writerow(["case", "threads", "metric", "base", "head", "change_percent",
                     "base_min", "base_max", "head_min", "head_max"])
    for case in cases:
        for t in threads:
            for metric in grouped[case, t, base][0]:
                x, y = ([row[metric] for row in grouped[case, t, rev]] for rev in (base, head))
                a, b = median(x), median(y)
                label = "loads_per_wave" if metric == "loads" and case == "dict-wave" else metric
                output.writerow([case, t, label, a, b, round(100 * (b / a - 1), 2) if a else "",
                                 min(x), max(x), min(y), max(y)])


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("results", type=argparse.FileType("r"))
    cli.add_argument("--base", required=True)
    cli.add_argument("--head", required=True)
    cli.add_argument("--forks", type=int, default=3)
    cli.add_argument("--threads", type=int, nargs="+", default=[1, 64])
    cli.add_argument("--cases", choices=CASES, nargs="+", default=CASES)
    args = cli.parse_args()
    summarize(csv.DictReader(args.results), args.base, args.head, args.forks, args.threads, args.cases)
