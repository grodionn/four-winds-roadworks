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


def version_table():
    """Only tag a patch release after trying the same JAR on all of its loaders."""
    versions = json.loads((ROOT / "gradle/targets.json").read_text(encoding="utf-8"))
    claimed = set(versions)
    for game, config in versions.items():
        for patch in config.get("testedPatches", []):
            if (not re.fullmatch(r"[2-9]\d+\.\d+", game) or not isinstance(patch, str)
                    or not re.fullmatch(re.escape(game) + r"\.[1-9]\d*", patch) or patch in claimed):
                raise ValueError(f"Unexpected or duplicate Minecraft patch {patch} for {game}")
            claimed.add(patch)
    return versions


def builds():
    targets = {}
    for game, config in version_table().items():
        if not re.fullmatch(r"\d+\.\d+(?:\.\d+)?", game):
            raise ValueError(f"Unknown Minecraft version {game}")
        for loader in config["loaders"]:
            allowed = {"forge", "legacy-fabric"} if game == "1.12.2" else {"forge", "fabric", "neoforge"}
            if loader not in allowed:
                raise ValueError(f"Unknown loader {loader} for {game}")
            toolchain = config.get("overrides", {}).get(loader, config)
            if toolchain["wrapper"] not in ("gradlew", "gradle/4/gradlew", "gradle/9/gradlew"):
                raise ValueError(f"Unknown Gradle wrapper for {game}")
            # setup-java runs Gradle with the last JDK. 1.16.5 compiles on 17 before converting to 8.
            jdks = [config["java"]]
            if game == "1.16.5":
                jdks.append(17)
            if toolchain["jdk"] not in jdks:
                jdks.append(toolchain["jdk"])
            path = ROOT / "loaders" / loader / game
            targets[path] = dict(loader=loader, minecraft=game, project=path.relative_to(ROOT).as_posix(),
                                 wrapper=toolchain["wrapper"], java=config["java"], jdks="\n".join(map(str, jdks)))
    projects = {f.parent for f in (ROOT / "loaders").glob("*/*/build.gradle")}
    if not targets or targets.keys() != projects:
        changed = sorted(p.relative_to(ROOT).as_posix() for p in targets.keys() ^ projects)
        raise ValueError(f"Check gradle/targets.json against the Gradle projects: {changed}")
    return targets


def minecraft_range(game):
    """A 26.x drop accepts patch releases. Older builds pin one Minecraft version."""
    if game.startswith("1."):
        return f"[{game}]"
    year, drop = game.split(".")[:2]
    return f"[{game},{year}.{int(drop) + 1})"


def check_classes(archive, names, java):
    # The runner JDK can be newer than the JRE that actually loads the mod.
    for name in sorted(names):
        if not name.endswith(".class"):
            continue
        with archive.open(name) as stream:
            header = stream.read(8)
        if len(header) != 8 or not header.startswith(b"\xca\xfe\xba\xbe"):
            raise ValueError(f"{archive.filename}: invalid class header in {name}")
        minor, major = int.from_bytes(header[4:6]), int.from_bytes(header[6:8])
        if major < 45 or major > java + 44 or (major >= 56 and minor != 0):
            raise ValueError(f"{archive.filename}: {name} has class version {major}.{minor}, expected Java {java} or older")


def check_resources(archive, names):
    registered = set()
    for name in sorted(names):
        if not name.endswith((".json", ".mcmeta")):
            continue
        try:
            data = json.loads(archive.read(name))
        except ValueError as error:
            raise ValueError(f"{archive.filename}: invalid JSON in {name}: {error}") from error
        if name.endswith(".mixins.json"):
            for side in ("mixins", "client", "server"):
                for cls in data.get(side, []):
                    classfile = (data["package"] + "." + cls).replace(".", "/") + ".class"
                    if classfile not in names:
                        raise ValueError(f"{archive.filename}: {name} references missing mixin {classfile}")
                    registered.add(classfile)

    # Nested classes belong to their enclosing mixin and have no entry of their own.
    for name in sorted(names - registered):
        if name.startswith("dev/fourwinds/roads/mixin/") and name.endswith(".class") and "$" not in name:
            raise ValueError(f"{archive.filename}: unregistered mixin {name}")


def verify(jar, loader, game, version):
    def require(condition, message):
        if not condition:
            raise ValueError(f"{jar.name}: {message}")

    with zipfile.ZipFile(jar) as archive:
        entries = [item.filename for item in archive.infolist() if not item.is_dir()]
        names = set(entries)
        require(len(names) == len(entries), "duplicate JAR entries")
        require(not any(n.startswith(("com/terraformersmc/", "io/github/prospector/")) for n in names),
                "Mod Menu interfaces must stay out of the JAR")
        require(archive.testzip() is None, "damaged archive")
        classic = game == "1.12.2"
        if classic and loader == "forge":
            descriptor = "mcmod.info"
            metadata, = json.loads(archive.read(descriptor))
            require(metadata["modid"] == MOD and metadata["mcversion"] == game, "wrong Forge 1.12.2 target")
            require(archive.read("version.properties").decode().strip() == f"{MOD}.version={version}",
                    "inconsistent Forge 1.12.2 version")
        elif loader in {"fabric", "legacy-fabric"}:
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
        require(archive.read("four-winds.png") == (ROOT / "common/src/main/resources/four-winds.png").read_bytes(),
                "packaged mod icon differs from common/src/main/resources/four-winds.png")
        lang_dir = f"assets/{MOD}/lang/"
        suffix = ".lang" if classic else ".json"
        translations = {lang_dir + path.stem + suffix
                        for path in (ROOT / "common/src/main/resources" / lang_dir).glob("*.json")}
        require({n for n in names if n.startswith(lang_dir) and not n.endswith("/")} == translations,
                "packaged languages differ from the source translations")
        lighthouse = any(name.endswith("/coastal_lighthouse.nbt") for name in names)
        require(lighthouse == (classic or game == "1.16.5"), "missing lighthouse" if not lighthouse else "unused lighthouse")
        for name in ("crossroads_waypost", "village_waypost"):
            require(f"assets/{MOD}/models/block/{name}.json" in names, f"missing {name} model")
        require(f"assets/{MOD}/textures/block/waypost.png" in names, "missing waypost texture")
        if classic:
            require("dev/fourwinds/roads/LegacyRoads.class" in names, "missing 1.12.2 road generator")
            require(("dev/fourwinds/roads/ClassicRammer.class" in names) == (loader == "forge"),
                    "wrong rammer build for 1.12.2")
        else:
            loot_dir = "loot_tables" if game in {"1.16.5", "1.18.2", "1.19.2", "1.20.1"} else "loot_table"
            require(f"data/{MOD}/{loot_dir}/chests/roadside.json" in names, "missing roadside barrel loot table")
        require("dev/fourwinds/roads/RoadLayout.class" in names, "missing road layout")
        check_classes(archive, names, version_table()[game]["java"])
        check_resources(archive, names)
        if game == "1.16.5":
            for name in ("JvmDowngrader.md", "LGPLv2.1.md"):
                require(archive.read("META-INF/licenses/" + name) == (ROOT / "gradle/java8" / name).read_bytes(),
                        f"missing or changed licence file {name}")
        # These accessors must survive even if a source move drops both the class and its registration.
        required = {"1.16.5": "NoiseColumnInvoker", "1.18.2": "NoiseStateInvoker"}.get(game)
        if required:
            shared = "fourwindsroadworks.mixins.json"
            require(shared in names and required in json.loads(archive.read(shared)).get("mixins", []),
                    f"{required} is not registered in {shared}")


def stage(selected, release, output):
    output.parent.mkdir(parents=True, exist_ok=True)
    assets = {}
    with tempfile.TemporaryDirectory(dir=output.parent) as temporary:
        staging = Path(temporary)
        for project, (loader, game) in selected.items():
            prefix = f"four-winds-roadworks-{loader}"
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
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--matrix", action="store_true", help="Print the GitHub Actions build matrix")
    selection.add_argument("--project", type=Path, help="Stage one Gradle project's JAR for CI and print its path")
    args = parser.parse_args()
    settings = properties((ROOT / "gradle.properties").read_text())
    release = settings["modVersion"]
    if not re.fullmatch(r"(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}(?:-rc\.[1-9]\d*)?", release):
        parser.error(f"Invalid release version {release!r}")
    try:
        matrix = builds()
    except (ValueError, OSError, KeyError) as error:
        parser.error(str(error))
    if args.matrix:
        print(json.dumps({"include": list(matrix.values())}, separators=(",", ":")))
        parser.exit()
    targets = {path: (item["loader"], item["minecraft"]) for path, item in matrix.items()}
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
