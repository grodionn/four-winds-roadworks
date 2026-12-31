"""Check the editor test result and the settings saved when the client closed."""
import argparse
import hashlib
from pathlib import Path


def verify(profile: Path):
    log = (profile / "editor-check.log").read_text("utf8").splitlines()
    if not log or not log[-1].endswith(" COMPLETE") or any(" FAIL " in line for line in log):
        raise ValueError("missing COMPLETE or a failed assertion in editor-check.log")

    if (profile / "editor-check.idle").is_file():
        samples = [line.split()[2] for line in log if " IDLE minute=" in line]
        if samples != [f"minute={i}" for i in range(6)] or not any(" PASS idle and resume " in line for line in log):
            raise ValueError("missing idle samples or no proof of work after panning")

    if (profile / "editor-check.wayposts").is_file() and not any(" PASS wayposts " in line for line in log):
        raise ValueError("missing waypost motion check")

    jars = list((profile / "mods").glob("*.jar"))
    if len(jars) != 1:
        raise ValueError("expected exactly one test mod")
    sha = hashlib.sha256(jars[0].read_bytes()).hexdigest()
    if (profile / "SHA256.txt").read_text("utf8").strip() != f"{sha}  {jars[0].name}":
        raise ValueError("mod JAR does not match the staged build")

    plans = list((profile / "config" / "fourwindsroadworks" / "plans").glob("*.roadplan"))
    if len(plans) != 1:
        raise ValueError("expected one export from the cancelled world")
    lines = plans[0].read_text("utf8").splitlines()
    if ("seed 38473917" not in lines or sum(line.startswith("edit path ") for line in lines) != 2
            or not any(line.startswith("spawn ") for line in lines)):
        raise ValueError("the first world's exported plan changed")

    worlds = list((profile / "saves").glob("*/level.dat"))
    if len(worlds) != 1:
        raise ValueError("expected just the second world after Back and Create")
    edits = worlds[0].parent / "data" / "fourwindsroadworks" / "edits.txt"
    saved = [s for s in edits.read_text("utf8").splitlines() if s.strip() and not s.startswith("#")]
    if len(saved) != 1 or not saved[0].startswith("cut "):
        raise ValueError("saved second world lost its cut or inherited first-world paths")
    print("\n".join(log))
    print(f"PASS after shutdown ({sha})")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", type=Path)
    try:
        verify(parser.parse_args().profile)
    except (OSError, ValueError) as error:
        raise SystemExit(f"FAIL {error}") from error
