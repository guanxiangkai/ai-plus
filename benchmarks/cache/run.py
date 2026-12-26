"""在 Linux 上交替启动独立 JVM，输出每轮实测 CSV。"""
import argparse
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent
CASES = ("dict-hot", "dict-wave", "dict-wide", "lua-hot", "lua-wide", "spel-hot", "spel-wide", "web-hot")
HEADER = ("fork,revision,case,threads,keys,operations,elapsed_ns,ops_s,p50_ns,p95_ns,p99_ns,"
          "peak_kib,live_bytes,loads,gc_count,gc_ms")


def profiles(fork, index, case, capacity):
    pair = ["A", "B"] if (fork + index) % 2 else ["B", "A"]
    order = [(side, None) for side in pair]
    if capacity is not None and case.endswith("-wide"):
        order.insert((fork + index) % 3, ("B", capacity))
    return order


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--threads", type=int, nargs="+", default=[1, 64])
    parser.add_argument("--forks", type=int, default=3)
    parser.add_argument("--cases", choices=CASES, nargs="+", default=CASES)
    parser.add_argument("--quick", action="store_true")
    parser.add_argument("--extra-capacity", type=int)
    args = parser.parse_args()
    if args.extra_capacity is not None and args.extra_capacity < 1:
        parser.error("extra capacity must be positive")
    subprocess.run(["sha256sum", "--quiet", "-c", "SHA256SUMS"], cwd=ROOT, check=True)
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG", "HOME") if k in os.environ}
    times = ["400", "800", "10", "30"] if args.quick else ["3000", "5000", "50", "200"]
    print(HEADER, flush=True)
    for fork in range(1, args.forks + 1):
        for threads in args.threads:
            for index, case in enumerate(args.cases):
                for side, capacity in profiles(fork, index, case, args.extra_capacity):
                    rev = (ROOT / side / "revision").read_text().strip()
                    cmd = ["java", "-XX:ActiveProcessorCount=4", "-XX:+UseG1GC",
                           "-Xms128m", "-Xmx256m", "-XX:+ExitOnOutOfMemoryError",
                           "-cp", f"classes:common/*:{side}/*", "CacheBench", case,
                           str(threads), *times]
                    if capacity:
                        rev += f"@{capacity}"
                        cmd[1:1] = [f"-D{prefix}.cache.maximum-size={capacity}" for prefix in
                                    ("redis-plus.spel", "redis-plus.script", "jpa-plus.dict")]
                    run = subprocess.run(cmd, text=True, capture_output=True, timeout=145,
                                         env=env, cwd=ROOT)
                    if run.returncode:
                        raise RuntimeError(run.stderr + run.stdout)
                    row, = [s for s in run.stdout.splitlines() if s.startswith("RESULT,")]
                    data = row.split(",")[1:]
                    if len(data) != 14 or data[:2] != [case, str(threads)]:
                        raise ValueError(row)
                    if case == "dict-wave" and int(data[3]) != threads * int(times[-1]):
                        raise ValueError("wave count mismatch")
                    print(fork, rev, *data, sep=",", flush=True)


if __name__ == "__main__":
    main()
