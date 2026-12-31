"""Verify a set of Roadworks JARs or publish it from the manual Build workflow."""

import argparse
import hashlib
import http.client
import json
import os
import re
import subprocess
import time
import uuid
from pathlib import Path

import package_release as package

REPOSITORY = "grodionn/four-winds-roadworks"
RELEASES = f"/repos/{REPOSITORY}/releases"
CURSEFORGE = "minecraft.curseforge.com"
PROJECT_ID = 1840745
LOADERS = {"fabric": "Fabric", "legacy-fabric": "Fabric", "forge": "Forge", "neoforge": "NeoForge"}
SUMS = "SHA256SUMS.txt"


def require_main():
    if (os.getenv("GITHUB_EVENT_NAME") != "workflow_dispatch" or os.getenv("GITHUB_REPOSITORY") != REPOSITORY
            or os.getenv("GITHUB_REF") != "refs/heads/main"):
        raise ValueError("Run this operation manually on main in the Roadworks repository.")


def release_notes(version):
    require_main()
    # 0.8.0 shipped before this workflow. Rebuilding it would replace the original binaries.
    if tuple(map(int, version.split("-")[0].split("."))) <= (0, 8, 0):
        raise ValueError("Only releases newer than 0.8.0 can be published.")
    tag = f"v{version}"
    if os.getenv("RELEASE_TAG") != tag:
        raise ValueError(f"Enter the existing tag {tag} to publish this version.")
    commit = subprocess.run(["git", "rev-parse", "--verify", "--quiet", f"refs/tags/{tag}^{{commit}}"],
                            cwd=package.ROOT, capture_output=True, text=True)
    if commit.returncode or commit.stdout.strip() != os.environ["GITHUB_SHA"]:
        raise ValueError(f"{tag} must point to the main commit selected for this run.")
    sections = re.split(r"^## ", (package.ROOT / "CHANGELOG.md").read_text(encoding="utf-8"), flags=re.MULTILINE)
    heading, _, notes = sections[1].partition("\n") if len(sections) > 1 else ("", "", "")
    if heading != version or not notes.strip():
        raise ValueError(f"Add release notes under '## {version}' at the top of CHANGELOG.md.")
    return notes.strip()


def targets(version):
    result = {}
    for build in package.builds().values():
        game, loader = build["minecraft"], build["loader"]
        result[f"four-winds-roadworks-{game}-{loader}-{version}.jar"] = (game, loader, build["java"])
    return result


def verify_files(folder, version, jars, *, publishing=False):
    files = {p.name for p in folder.iterdir()}
    unexpected = (files - {SUMS}) ^ jars.keys()
    if unexpected:
        raise ValueError(f"Missing or unexpected files: {sorted(unexpected)}")
    hashes = {}
    for name, (game, loader, _) in jars.items():
        jar = folder / name
        package.verify(jar, loader, game, f"{version}+mc{game}")
        hashes[name] = hashlib.sha256(jar.read_bytes()).hexdigest()
    manifest = "".join(f"{hashes[name]}  {name}\n" for name in sorted(jars)).encode("ascii")
    if SUMS in files:
        if (folder / SUMS).read_bytes() != manifest:
            raise ValueError(f"{SUMS} does not match the JARs.")
    elif publishing:
        raise ValueError(f"Missing {SUMS} from the verified build.")
    else:
        (folder / SUMS).write_bytes(manifest)
    hashes[SUMS] = hashlib.sha256(manifest).hexdigest()
    print(f"Verified {len(jars)} JARs for {version} and {SUMS}.")
    return hashes


def secret(name):
    token = os.getenv(name, "")
    if not token or not token.isascii() or not token.isprintable() or " " in token:
        raise ValueError(f"Check {name} in the release environment.")
    return token


def request(host, method, path, headers, body=None):
    # A redirect must never forward an API token to another host.
    connection = http.client.HTTPSConnection(host, timeout=90)
    try:
        connection.request(method, path, body, {"User-Agent": "FourWindsRoadworks", **headers})
        response = connection.getresponse()
        if not 200 <= response.status < 300:
            raise ValueError(f"{host} returned HTTP {response.status} for {method} {path}.")
        return json.loads(response.read())
    finally:
        connection.close()


def github(method, path, data=None):
    headers = {"Authorization": "Bearer " + secret("GITHUB_TOKEN"),
               "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2026-03-10"}
    if method != "GET":
        # GitHub asks clients to leave a second between writes.
        time.sleep(1)
    if isinstance(data, Path):
        headers["Content-Type"] = "application/octet-stream"
        return request("uploads.github.com", method, path, headers, data.read_bytes())
    headers["Content-Type"] = "application/json"
    return request("api.github.com", method, path, headers, json.dumps(data).encode() if data else None)


def curseforge_versions(jars):
    require_main()
    headers = {"X-Api-Token": secret("CURSEFORGE_API_TOKEN")}
    types = request(CURSEFORGE, "GET", "/api/game/version-types", headers)
    categories = {item["id"]: item["slug"].casefold() for item in types}
    catalog = {}
    for entry in request(CURSEFORGE, "GET", "/api/game/versions", headers):
        type_id = entry.get("gameVersionTypeID", entry.get("gameVersionTypeId"))
        kind = categories.get(type_id, "")
        if kind.startswith("minecraft"):
            kind = "minecraft"
        catalog.setdefault((kind, entry["name"].casefold()), []).append(entry["id"])

    versions = package.version_table()
    ids = {}
    for name, (game, loader, java) in jars.items():
        ids[name] = []
        tags = [("minecraft", game), ("modloader", LOADERS[loader]), ("java", f"Java {java}"),
                ("environment", "Client"), ("environment", "Server")]
        tags.extend(("minecraft", patch) for patch in versions[game].get("testedPatches", []))
        for kind, label in tags:
            matches = catalog.get((kind, label.casefold()), [])
            if kind == "java" and not matches:
                print(f"{name}: CurseForge has no {label} tag. Skipping that tag.")
                continue
            if len(matches) != 1 or type(matches[0]) is not int or matches[0] <= 0:
                raise ValueError(f"Expected one CurseForge {kind} ID for {label}, found {matches}.")
            ids[name].append(matches[0])
        print(f"{name} -> {game}, {LOADERS[loader]}, Java {java}, Client, Server {ids[name]}")
    return ids


def relations(game, loader):
    """The installer needs Fabric API. The other projects supply optional biomes, destinations or road links."""
    projects = []
    if loader == "fabric":
        projects.append({"slug": "fabric-api", "type": "requiredDependency"})
    if game in ("1.12.2", "1.16.5"):
        return projects

    target = game, loader
    optional = []
    if target in {("1.18.2", "forge"), ("1.20.1", "forge"), ("1.21.1", "neoforge")}:
        optional.append("terrafirmacraft")
    optional.extend(["dungeon-and-taverns", "choicetheorems-overhauled-village", "towns-and-towers",
                     "explorify", "structory", "natures-spirit", "terralith", "biomes-o-plenty",
                     "oh-the-biomes-weve-gone", "regions-unexplored", "tectonic"])

    # YUNG's 1.21.1 NeoForge builds have their own project pages.
    suffix = "-fabric" if loader == "fabric" else ""
    yungs = "-neoforge" if target == ("1.21.1", "neoforge") else suffix
    for place in ("desert-temples", "jungle-temples", "witch-huts"):
        optional.append(f"yungs-better-{place}{yungs}")
    optional.extend(["repurposed-structures" + suffix, "when-dungeons-arise" + suffix])
    if loader != "fabric":
        optional.append("ice-and-fire-dragons")
    if target in {("1.19.2", "forge"), ("1.20.1", "forge"), ("1.20.1", "fabric"),
                  ("1.21.1", "neoforge"), ("1.21.1", "fabric")}:
        optional.append("via-romana")
    projects.extend({"slug": slug, "type": "optionalDependency"} for slug in optional)
    return projects


def upload_curseforge(jar, version, target, ids, notes):
    game, loader, _ = target
    label = "Legacy Fabric" if loader == "legacy-fabric" else LOADERS[loader]
    metadata = {"displayName": f"Four Winds Roadworks {version} ({label} {game})",
                "gameVersions": ids, "releaseType": "beta" if "-rc." in version else "release",
                "changelog": notes, "changelogType": "markdown"}
    projects = relations(game, loader)
    if projects:
        metadata["relations"] = {"projects": projects}
    boundary = uuid.uuid4().hex
    fields = (f'--{boundary}\r\nContent-Disposition: form-data; name="metadata"\r\n'
              f'Content-Type: application/json\r\n\r\n{json.dumps(metadata)}\r\n'
              f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{jar.name}"\r\n'
              'Content-Type: application/java-archive\r\n\r\n')
    body = fields.encode() + jar.read_bytes() + f"\r\n--{boundary}--\r\n".encode()
    headers = {"X-Api-Token": secret("CURSEFORGE_API_TOKEN"),
               "Content-Type": f"multipart/form-data; boundary={boundary}"}
    result = request(CURSEFORGE, "POST", f"/api/projects/{PROJECT_ID}/upload-file", headers, body)
    if type(result.get("id")) is not int or result["id"] <= 0:
        raise ValueError(f"No CurseForge file ID returned for {jar.name}.")
    return str(result["id"])


def find_release(tag, title):
    # GitHub can return an untagged-* placeholder after a draft edit.
    # Prefer the real tag. The caller checks the run, commit and checksums before resuming.
    untagged = []
    page = 1
    while True:
        releases = github("GET", f"{RELEASES}?per_page=100&page={page}")
        for release in releases:
            if release["tag_name"] == tag:
                return release
            if release["tag_name"].startswith("untagged-") and release["name"] == title:
                untagged.append(release)
        if len(releases) < 100:
            if len(untagged) > 1:
                raise ValueError(f"Multiple releases for {tag}. Check the existing uploads before retrying.")
            return untagged[0] if untagged else None
        page += 1


def publish(folder, version, jars, hashes, notes):
    ids = curseforge_versions(jars)
    tag = f"v{version}"
    run = os.environ["GITHUB_RUN_ID"]
    header = f"Actions run {run} at {os.environ['GITHUB_SHA']} with {SUMS} {hashes[SUMS]}"
    status = dict.fromkeys(jars, "READY")

    def progress():
        return header + "\n\n" + "\n".join(f"{name} {state}" for name, state in status.items())

    title = f"Four Winds Roadworks {version}"
    draft = find_release(tag, title)
    if draft is None:
        draft = github("POST", RELEASES, {"tag_name": tag, "target_commitish": os.environ["GITHUB_SHA"],
                                         "name": title, "draft": True,
                                         "prerelease": "-rc." in version, "body": progress()})
    else:
        lines = (draft["body"] or "").splitlines()
        if not draft["draft"] or not lines or lines[0] != header:
            raise ValueError(f"{tag} already has a release or a draft from another build.")
        status = dict(line.split() for line in lines[2:])
        if status.keys() != jars.keys() or len(lines) != len(jars) + 2:
            raise ValueError("The draft no longer lists each JAR exactly once.")
        for name, state in status.items():
            if state != "READY" and not re.fullmatch(r"[1-9][0-9]*", state):
                raise ValueError(f"Check {name} on CurseForge before retrying. See CONTRIBUTING.md.")
        accepted = [state for state in status.values() if state != "READY"]
        if len(set(accepted)) != len(accepted):
            raise ValueError("Two JARs in the draft have the same CurseForge file ID.")

    path = f"{RELEASES}/{draft['id']}"
    uploaded = {asset["name"]: asset for asset in draft["assets"]}
    if uploaded.keys() - hashes.keys():
        raise ValueError("Unexpected assets in the GitHub draft.")
    for name in sorted(hashes, key=lambda n: n not in uploaded):
        asset = uploaded.get(name)
        if asset is None:
            asset = github("POST", f"{path}/assets?name={name}", folder / name)
        if asset["state"] != "uploaded" or asset.get("digest") != "sha256:" + hashes[name]:
            raise ValueError(f"Check the incomplete or mismatched GitHub asset {name}.")

    # A lost POST response can mean CurseForge accepted the file. Record the attempt
    # before sending it so a retry cannot silently upload the same file twice.
    for name, target in jars.items():
        if status[name] != "READY":
            continue
        status[name] = "PENDING"
        github("PATCH", path, {"tag_name": tag, "body": progress()})
        status[name] = upload_curseforge(folder / name, version, target, ids[name], notes)
        print(f"CurseForge accepted {name} as file {status[name]}.", flush=True)
        github("PATCH", path, {"tag_name": tag, "body": progress()})
    result = github("PATCH", path, {"tag_name": tag, "draft": False, "body": notes})
    if result["draft"] or result["tag_name"] != tag:
        raise ValueError(f"Check GitHub release {draft['id']} before retrying. CurseForge already has the files.")
    print(result["html_url"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=("verify", "check-tag", "check-curseforge", "publish"))
    parser.add_argument("folder", type=Path, nargs="?")
    args = parser.parse_args()
    version = package.properties((package.ROOT / "gradle.properties").read_text())["modVersion"]
    jars = targets(version)
    if args.operation == "check-tag":
        release_notes(version)
    elif args.operation == "check-curseforge":
        curseforge_versions(jars)
    else:
        if args.folder is None:
            parser.error("Pass the folder containing the release JARs.")
        publishing = args.operation == "publish"
        hashes = verify_files(args.folder, version, jars, publishing=publishing)
        if publishing:
            publish(args.folder, version, jars, hashes, release_notes(version))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, http.client.HTTPException) as error:
        raise SystemExit(str(error)) from None
