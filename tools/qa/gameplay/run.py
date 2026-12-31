"""Build an isolated NeoForge 1.21.1 test mod, then create and reload a disposable world."""
import argparse
import csv
import hashlib
import json
import math
import os
import shutil
import subprocess
import sys
import zipfile
from collections import defaultdict
from pathlib import Path


def build(server, game, target, jdk):
    libraries = server / "libraries"
    args_name = "win_args.txt" if os.name == "nt" else "unix_args.txt"
    (launch,) = (libraries / "net/neoforged/neoforge").glob(f"21.1.*/{args_name}")
    classes = target / "classes"
    classes.mkdir()
    classpath = [game, *launch.parent.glob("*-server.jar"), *libraries.rglob("*.jar")]
    options = target / "javac.args"
    options.write_text('-classpath "' + os.pathsep.join(p.as_posix() for p in classpath) + '"\n', encoding="utf8")
    subprocess.run([jdk / "bin/javac", "-proc:none", "-encoding", "UTF-8", "@" + str(options),
                    "-d", classes, *sorted(Path(__file__).resolve().parent.glob("*.java"))], check=True)
    mods = target / "mods"
    mods.mkdir()
    shutil.copy2(game, mods / game.name)
    with zipfile.ZipFile(mods / "gameplay-check.jar", "w") as jar:
        for path in classes.rglob("*.class"):
            jar.write(path, path.relative_to(classes).as_posix())
        jar.writestr("META-INF/neoforge.mods.toml", '''modLoader="javafml"
loaderVersion="[4,)"
license="MIT"
[[mods]]
modId="fourwinds_checks"
version="1.0.0"
displayName="Four Winds server test"
[[dependencies.fourwinds_checks]]
modId="fourwindsroadworks"
type="required"
versionRange="[0.7.1,)"
ordering="AFTER"
side="SERVER"
''')
    shutil.copytree(libraries, target / "libraries")
    return "@" + launch.relative_to(server).as_posix()


def measurements(path):
    grouped = defaultdict(list)
    with path.open(encoding="utf8", newline="") as file:
        for row in csv.DictReader(file):
            grouped[row["phase"]].append(row)
    result = {}
    for name, rows in grouped.items():
        samples = sorted(int(r["event_ns"]) / 1e6 for r in rows)
        result[name] = {
            "ticks": len(samples),
            "p95_ms": round(samples[math.ceil(len(samples) * 0.95) - 1], 4),
            "p99_ms": round(samples[math.ceil(len(samples) * 0.99) - 1], 4),
            "over_50_ms": sum(s > 50 for s in samples),
            "chunk_loads": sum(int(r["chunk_loads"]) for r in rows)
        }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server", type=Path, required=True, help="installed NeoForge 1.21.1 server")
    parser.add_argument("--jar", type=Path, required=True, help="gameplay JAR under test")
    parser.add_argument("--jdk", type=Path, required=True, help="JDK 21 home")
    parser.add_argument("--work", type=Path, required=True, help="new directory for this test")
    parser.add_argument("--baseline", action="store_true", help="compare an older JAR without mode tests or required wet-only probes")
    parser.add_argument("--grief", metavar="TEXT", help="only the walks through other people's builds whose name has TEXT, for work on one of them")
    args = parser.parse_args()
    server, game, work, jdk = (p.resolve() for p in (args.server, args.jar, args.work, args.jdk))
    eula = server / "eula.txt"
    if "eula=true" not in eula.read_text().splitlines():
        parser.error("use an installed server with its EULA already accepted")
    if work.is_relative_to(server):
        parser.error("choose a work directory outside the original server")
    work.mkdir(parents=True)
    tmp = work / "tmp"
    tmp.mkdir()
    os.environ.update(TEMP=str(tmp), TMP=str(tmp))
    launch = build(server, game, work, jdk)
    shutil.copy2(eula, work / eula.name)
    (work / "server.properties").write_text("""level-name=world
level-seed=38473917
online-mode=false
server-ip=127.0.0.1
server-port=0
enable-rcon=false
view-distance=5
simulation-distance=4
spawn-protection=0
spawn-monsters=false
pause-when-empty-seconds=0
max-tick-time=-1
""", encoding="ascii")
    report = {"jar": game.name, "sha256": hashlib.sha256((work / "mods" / game.name).read_bytes()).hexdigest(),
              "loader": launch, "seed": 38473917, "baseline": args.baseline, "status": "running"}
    def write_report(status):
        report["status"] = status
        (work / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf8")

    write_report("running")
    findings = []
    for phase in ["create", "reload"] if args.grief is None else ["create"]:
        log = work / f"{phase}.log"
        cmd = [jdk / "bin/java", "-Xmx3G", "-XX:ActiveProcessorCount=3", "-Djava.awt.headless=true",
               "-Dfourwinds.check.baseline=" + str(args.baseline).lower(),
               *([] if args.grief is None else ["-Dfourwinds.check.grief=" + args.grief]),
               "-Djava.io.tmpdir=" + str(tmp), "-Dfourwinds.check=" + phase, launch, "nogui"]
        try:
            with log.open("wb") as stream:
                subprocess.run(cmd, cwd=work, stdout=stream, stderr=subprocess.STDOUT,
                               stdin=subprocess.DEVNULL, timeout=600, check=True,
                               creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        except (OSError, subprocess.SubprocessError):
            write_report("incomplete")
            raise
        lines = log.read_text(encoding="utf8", errors="replace").splitlines()
        checks = [s.split("[gameplay] ", 1)[1] for s in lines if "[gameplay] " in s]
        ticks = work / f"{phase}-ticks.csv"
        errors = [s for s in lines if "/ERROR]" in s or "/FATAL]" in s]
        timings = measurements(ticks) if ticks.exists() else {}
        report[phase] = {"checks": checks, "timings": timings, "errors": errors}
        findings.extend(s for s in checks if s.startswith("FINDING"))
        findings.extend(errors)
        write_report("running")
        required = {"idle", "walk", "mounted"}
        if phase == "create":
            required.update({"disabled", "rammer", "map", "track"})
            if not args.baseline:
                required.update({"straight", "obstacles", "pits", "crossing", "grief"})
        if any(s.startswith("FAIL ") for s in checks):
            write_report("failed")
            print(f"Assertion failed. See {log}", file=sys.stderr)
            return 1
        if (f"COMPLETED {phase}" not in checks or f"STOPPED {phase}" not in checks
                or args.grief is None and not required.issubset(timings) or any(s.startswith("ERROR ") for s in checks)):
            write_report("incomplete")
            print(f"Missing checks or server failure. See {log}", file=sys.stderr)
            return 2
        print(*checks, sep="\n", flush=True)
    if args.grief is not None:
        write_report("partial")
        return 0
    if findings:
        write_report("failed")
        print(f"{len(findings)} gameplay finding(s). See {work / 'report.json'}", file=sys.stderr)
        return 1
    write_report("passed")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        print(f"Cannot finish server checks. {error}", file=sys.stderr)
        raise SystemExit(2) from None
