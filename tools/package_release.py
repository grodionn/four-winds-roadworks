"""Validate installable JARs and stage the release assets. Requires Python 3.11+."""
import argparse
import hashlib
import json
import re
import tempfile
import tomllib
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MOD = "fourwindsroadworks"
DESCRIPTORS = {"fabric.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml", "mcmod.info"}


def properties(text):
    return dict(line.split("=", 1) for line in text.splitlines() if line and not line.startswith("#"))


def projects(default_game):
    result = {ROOT: ("neoforge", default_game)}
    for build in sorted((ROOT / "ports").glob("*/build.gradle")):
        loader, game = build.parent.name.rsplit("-", 1)
        if game == "1.12.2":  # A local checkout may still contain the archived ports.
            continue
        if loader not in {"forge", "fabric", "neoforge"} or not re.fullmatch(r"\d+\.\d+(?:\.\d+)?", game):
            raise ValueError(f"Unknown release target {build.parent.name}")
        result[build.parent] = (loader, game)
    return result


def minecraft_range(game):
    """The Minecraft range a Forge or NeoForge build declares: one release, or for 26.x the whole drop."""
    if game.startswith("1."):
        return f"[{game}]"
    year, drop = game.split(".")[:2]
    return f"[{game},{year}.{int(drop) + 1})"


def verify(jar, loader, game, version):
    def require(condition, message):
        if not condition:
            raise ValueError(f"{jar.name}: {message}")

    with zipfile.ZipFile(jar) as archive:
        names = set(archive.namelist())
        require(archive.testzip() is None, "damaged archive")
        if loader == "fabric":
            descriptor = "fabric.mod.json"
            metadata = json.loads(archive.read(descriptor))
            require(metadata["id"] == MOD and metadata["depends"]["minecraft"] in (game, "~" + game), "wrong Fabric target")
        else:
            descriptor = "META-INF/neoforge.mods.toml" if loader == "neoforge" else "META-INF/mods.toml"
            config = tomllib.loads(archive.read(descriptor).decode())
            mod, = config["mods"]
            dependencies = {entry["modId"]: entry for entry in config["dependencies"][MOD]}
            require(mod["modId"] == MOD and loader in dependencies, "wrong Forge/NeoForge target")
            require(dependencies["minecraft"]["versionRange"] == minecraft_range(game), "wrong Minecraft range")
            metadata = {"version": mod["version"], "license": config["license"]}
        require(names & DESCRIPTORS == {descriptor}, "unexpected loader metadata")
        require(metadata["version"] == version and metadata["license"] == "MIT", "wrong version or licence")
        require(archive.read("META-INF/LICENSE").decode().splitlines() == (ROOT / "LICENSE").read_text().splitlines(),
                "licence notice does not match the repository")
        require(archive.read("four-winds.png") == (ROOT / "src/main/resources/four-winds.png").read_bytes()
                == (ROOT / "art/four-winds-preview.png").read_bytes(), "mod icon and project cover must match")
        lang_dir = f"assets/{MOD}/lang/"
        translations = {lang_dir + path.name for path in (ROOT / "src/main/resources" / lang_dir).glob("*.json")}
        require({n for n in names if n.startswith(lang_dir) and not n.endswith("/")} == translations,
                "packaged languages differ from the source translations")
        # Only the 1.16.5 generator builds piers with lighthouses.
        lighthouse = any(name.endswith("/coastal_lighthouse.nbt") for name in names)
        require(lighthouse == (game == "1.16.5"), "missing lighthouse" if not lighthouse else "unused lighthouse")
        for name in ("crossroads_waypost", "village_waypost"):
            require(f"assets/{MOD}/models/block/{name}.json" in names, f"missing {name} model")
        require(f"assets/{MOD}/textures/block/waypost.png" in names, "missing waypost texture")
        if game == "1.16.5":
            # These builds run on Java 8, whose class files are version 52. The 1.16.5 build is written for Java 17
            # and rewritten by JvmDowngrader (ports/1.16.gradle), so its jar carries that library's licence.
            newer = sorted(n for n in names if n.endswith(".class") and int.from_bytes(archive.read(n)[6:8], "big") > 52)
            require(not newer, f"{len(newer)} classes need a Java newer than 8, the first is {newer[:1]}")
            for name in ("JvmDowngrader.md", "LGPLv2.1.md"):
                require(archive.read("META-INF/licenses/" + name) == (ROOT / "ports/java8" / name).read_bytes(),
                        f"missing or changed licence file {name}")
        # An accessor can compile and be in the JAR while an old processResources
        # result still leaves it unregistered. Check the other direction too.
        required = {"1.16.5": "NoiseColumnInvoker", "1.18.2": "NoiseStateInvoker"}.get(game)
        if required:
            shared = "fourwindsroadworks.mixins.json"
            require(shared in names and required in json.loads(archive.read(shared)).get("mixins", []),
                    f"{required} is not registered in {shared}")
        for name in names:
            if name.endswith(".mixins.json"):
                mixins = json.loads(archive.read(name))
                for side in ("mixins", "client", "server"):
                    for cls in mixins.get(side, []):
                        classfile = (mixins["package"] + "." + cls).replace(".", "/") + ".class"
                        require(classfile in names, f"missing mixin {classfile}")


def stage(selected, release, output):
    output.parent.mkdir(parents=True, exist_ok=True)
    assets = {}
    with tempfile.TemporaryDirectory(dir=output.parent) as temporary:
        staging = Path(temporary)
        for project, (loader, game) in selected.items():
            prefix = "four-winds-roadworks" if project == ROOT else f"four-winds-roadworks-{loader}"
            version = f"{release}+mc{game}"
            source = project / "build/libs" / f"{prefix}-{version}.jar"
            if not source.is_file():
                raise ValueError(f"Build {project.relative_to(ROOT)} first. Missing {source.name}")
            filename = f"four-winds-roadworks-{game}-{loader}-{release}.jar"
            staged = staging / filename
            data = source.read_bytes()
            staged.write_bytes(data)
            verify(staged, loader, game, version)
            assets[filename] = hashlib.sha256(data).hexdigest()
        checksums = "".join(f"{assets[name]}  {name}\n" for name in sorted(assets))
        (staging / "SHA256SUMS.txt").write_bytes(checksums.encode("ascii"))
        output.mkdir(exist_ok=True)
        unknown = {p.name for p in output.iterdir()} - set(assets) - {"SHA256SUMS.txt"}
        if unknown:
            raise ValueError(f"Unexpected files in {output}: {', '.join(sorted(unknown))}")
        for name in [*assets, "SHA256SUMS.txt"]:
            (staging / name).replace(output / name)
    return sorted(output / name for name in assets)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", type=Path, help="Stage one Gradle project's JAR for CI and print its path")
    args = parser.parse_args()
    settings = properties((ROOT / "gradle.properties").read_text())
    release = settings["modVersion"]
    if not re.fullmatch(r"(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}(?:-rc\.[1-9]\d*)?", release):
        parser.error(f"Invalid release version {release!r}")
    targets = projects(settings["neoMinecraftVersion"])
    output = ROOT / "build/distributions" / f"v{release}"
    if args.project is not None:
        project = args.project.resolve()
        if project not in targets:
            parser.error(f"Unknown Gradle project {project}")
        targets = {project: targets[project]}
        output = project / "build/release-asset" / f"v{release}"
    try:
        jars = stage(targets, release, output)
    except (ValueError, OSError, KeyError, zipfile.BadZipFile) as error:
        parser.exit(1, f"{error}\n")
    print(jars[0] if args.project is not None else output)
