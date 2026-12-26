"""用已完成 Gradle 构建的两个干净工作树生成隔离的测试目录。"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess

HERE = Path(__file__).resolve().parent
MODULES = ("jpa-plus-core", "jpa-plus-field", "jpa-plus-starter",
           "redis-plus-core", "redis-plus-cache", "web-plus-core", "web-plus-dict")
LIBS = {"spring-core", "spring-expression", "spring-beans", "spring-context", "spring-tx",
        "spring-data-redis", "spring-data-commons", "spring-data-keyvalue", "spring-aop",
        "slf4j-api", "commons-logging", "caffeine", "reactor-core", "reactive-streams",
        "HdrHistogram", "jspecify"}


def git(root, *args):
    return subprocess.check_output(["git", "-C", root, *args], text=True).strip()


def resolve(root, dest, rev):
    sha = git(root, "rev-parse", "--verify", rev + "^{commit}")
    if git(root, "rev-parse", "HEAD^{tree}") != git(root, "rev-parse", sha + "^{tree}") or git(root, "status", "--porcelain"):
        raise ValueError(f"source mismatch: {root}")
    dest.mkdir()
    versions = dict(line.strip().split("=", 1) for line in
                    (root / "gradle/module-versions.properties").read_text().splitlines()
                    if "=" in line and not line.startswith("#"))
    for module in MODULES:
        src = root / module.rsplit("-", 1)[0] / module / "build/libs"
        shutil.copyfile(src / f"{module}-{versions[module]}.jar", dest / (module + ".jar"))
    locks = ["web-plus/web-plus-dict", "redis-plus/redis-plus-governance", "jpa-plus/jpa-plus-starter"]
    libs = set()
    for path in locks:
        for line in (root / path / "gradle.lockfile").read_text().splitlines():
            fields = line.partition("=")[0].split(":")
            if len(fields) == 3 and fields[1] in LIBS:
                libs.add(tuple(fields))
    if len(libs) != len(LIBS) or {row[1] for row in libs} != LIBS:
        raise ValueError(f"missing or inconsistent locks: {sorted(libs)}")
    (dest / "revision").write_text(sha + "\n")
    return libs


def prepare():
    cli = argparse.ArgumentParser()
    for name in ("before", "after", "output"):
        cli.add_argument(name, type=Path)
    cli.add_argument("--base", required=True)
    cli.add_argument("--head", required=True)
    args = cli.parse_args()
    out = args.output.resolve()
    out.mkdir()
    libs = resolve(args.before, out / "A", args.base)
    if libs != resolve(args.after, out / "B", args.head):
        raise ValueError("libraries differ")
    common = out / "common"
    common.mkdir()
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    for group, module, version in sorted(libs):
        jar, = (cache / group / module / version).glob(f"*/{module}-{version}.jar")
        shutil.copy(jar, common)
    subprocess.run(["javac", "-proc:none", "--release", "25", "-cp", "common/*:A/*",
                    "-d", "classes", HERE / "CacheBench.java"], cwd=out, check=True)
    shutil.copy(HERE / "run.py", out)
    with (out / "SHA256SUMS").open("x") as f:
        for file in sorted(out.rglob("*")):
            if file.is_file() and file.name != "SHA256SUMS":
                print(hashlib.sha256(file.read_bytes()).hexdigest(), "", file.relative_to(out), file=f)


if __name__ == "__main__":
    prepare()
