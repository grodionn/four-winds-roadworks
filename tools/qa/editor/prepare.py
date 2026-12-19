"""Build the external editor check and prepare a new, muted test directory."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", type=Path, help="new directory, also the client working directory")
    parser.add_argument("mod", type=Path, help="Four Winds NeoForge 1.21.1 game JAR")
    parser.add_argument("--jdk", type=Path, help="JDK 21 home, defaults to tools on PATH")
    parser.add_argument("--idle-asm", type=Path, help="enable the five-minute upload check using the loader's ASM 9 JAR")
    parser.add_argument("--wayposts", action="store_true", help="check nearby and distant waypost motion after world creation")
    args = parser.parse_args()
    src = Path(__file__).resolve().parent
    game = args.profile.resolve()
    mod = args.mod.resolve(strict=True)
    if not mod.is_file() or mod.suffix != ".jar":
        parser.error("expected a game JAR")
    game.mkdir(parents=True, exist_ok=False)
    for folder in ("config", "mods", "tmp"):
        (game / folder).mkdir()
    jdk = args.jdk / "bin" if args.jdk else Path()
    agent = game / "editor-agent.jar"
    with tempfile.TemporaryDirectory(dir=game / "tmp") as temp:
        path = Path(temp)
        classes = path / "classes"
        classes.mkdir()
        manifest = path / "manifest.mf"
        entry = "UploadCheck" if args.idle_asm else "EditorCheck"
        manifest.write_text(f"Premain-Class: {entry}\n\n", encoding="ascii")
        extra = ["-classpath", args.idle_asm.resolve(strict=True), src / "UploadCheck.java"] if args.idle_asm else []
        subprocess.run([jdk / "javac", "--release", "21", "-encoding", "UTF-8", "-d", classes,
                        *extra, src / "EditorCheck.java", src / "Eviction.java", src / "WaypostCheck.java"], check=True)
        subprocess.run([jdk / "jar", "cfm", agent, manifest, "-C", classes, "."], check=True)

    target = game / "mods" / mod.name
    shutil.copyfile(mod, target)
    sha = hashlib.sha256(target.read_bytes()).hexdigest()
    (game / "SHA256.txt").write_text(f"{sha}  {mod.name}\n", encoding="utf8")
    (game / "config" / "fourwindsroadworks.properties").write_text("previewNewWorlds=true\n", encoding="ascii")
    (game / "options.txt").write_text(
        "lang:en_us\nonboardAccessibility:false\ntutorialStep:none\nsoundCategory_master:0.0\n"
        "renderDistance:5\nsimulationDistance:5\nguiScale:2\nmaxFps:35\nenableVsync:false\n"
        "graphicsMode:0\nfullscreen:false\npauseOnLostFocus:false\noverrideWidth:1280\noverrideHeight:720\n", encoding="ascii")
    (game / "editor-check.disposable").touch()
    if args.idle_asm:
        (game / "editor-check.idle").touch()
    if args.wayposts:
        (game / "editor-check.wayposts").touch()
    print(f"{sha}  {target.name}")
    print(f'Working directory and game directory: {game}')
    print(f'Extra JVM argument: "-javaagent:{agent}"')


if __name__ == "__main__":
    main()
