"""Exercise the manual release workflow with two small files and no network."""

import hashlib
import json
import tempfile
import unittest
from email import policy
from email.parser import BytesParser
from pathlib import Path
from unittest.mock import patch

import publish_release as release


class PublishChecks(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.folder = self.root / "jars"
        self.folder.mkdir()
        self.env = {"GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_REPOSITORY": release.REPOSITORY,
                    "GITHUB_REF": "refs/heads/main", "GITHUB_SHA": "abc", "GITHUB_RUN_ID": "27",
                    "RELEASE_TAG": "v0.8.1", "CURSEFORGE_API_TOKEN": "cf-test", "GITHUB_TOKEN": "gh-test"}
        self.enterContext(patch.object(release.os, "environ", self.env))
        self.enterContext(patch.object(release.package, "ROOT", self.root))
        builds = {loader: {"loader": loader, "minecraft": "1.21.1", "java": 21} for loader in ("fabric", "neoforge")}
        self.enterContext(patch.object(release.package, "builds", return_value=builds))
        self.verify = self.enterContext(patch.object(release.package, "verify"))
        self.enterContext(patch.object(release.time, "sleep"))
        self.git = self.enterContext(patch.object(release.subprocess, "run"))
        self.git.return_value.stdout = "abc\n"
        self.git.return_value.returncode = 0
        self.api = self.enterContext(patch.object(release, "request", side_effect=self.request))
        self.enterContext(patch("builtins.print"))
        self.types = [{"slug": slug, "id": i} for i, slug in enumerate(
            ["minecraft-1-21", "modloader", "environment", "java"], 1)]
        self.versions = [{"name": name, "id": i, "gameVersionTypeID": kind} for i, (name, kind) in enumerate(
            [("1.21.1", 1), ("Fabric", 2), ("NeoForge", 2), ("Client", 3), ("Server", 3), ("Java 21", 4)], 1)]
        self.table = self.root / "gradle/targets.json"
        self.table.parent.mkdir()
        self.table.write_text(json.dumps({"1.21.1": {}}))
        self.draft = None
        self.uploads = []
        self.timeout = None
        self.prepare("0.8.1")

    def prepare(self, version):
        self.env["RELEASE_TAG"] = f"v{version}"
        (self.root / "gradle.properties").write_text(f"modVersion={version}\n")
        (self.root / "CHANGELOG.md").write_text(f"## {version}\n\nNew roads.\n\n## 0.7.2\n\nOld roads.")
        self.files = [self.folder / name for name in release.targets(version)]
        for file in self.files:
            file.write_bytes(file.name.encode())

    def run_command(self, operation):
        with patch("sys.argv", ["publish_release.py", operation, str(self.folder)]):
            release.main()

    def request(self, host, method, path, headers, body=None):
        if host == release.CURSEFORGE:
            self.assertEqual(headers["X-Api-Token"], "cf-test")
            self.assertNotIn("Authorization", headers)
            if method == "GET":
                if path == "/api/game/version-types":
                    return self.types
                self.assertEqual(path, "/api/game/versions")
                return self.versions
            self.assertEqual((method, path), ("POST", "/api/projects/1840745/upload-file"))
            content = f"Content-Type: {headers['Content-Type']}\r\n\r\n".encode() + body
            message = BytesParser(policy=policy.default).parsebytes(content)
            metadata, jar = message.iter_parts()
            self.assertEqual(metadata.get_param("name", header="content-disposition"), "metadata")
            self.assertEqual(jar.get_param("name", header="content-disposition"), "file")
            self.assertEqual(jar.get_payload(decode=True), jar.get_filename().encode())
            self.uploads.append(json.loads(metadata.get_payload(decode=True)))
            if len(self.uploads) == self.timeout:
                raise TimeoutError("Lost the response")
            return {"id": len(self.uploads)}

        self.assertEqual(headers["Authorization"], "Bearer gh-test")
        self.assertNotIn("X-Api-Token", headers)
        if host == "uploads.github.com":
            name = path.split("?name=")[1]
            asset = {"name": name, "state": "uploaded", "digest": "sha256:" + hashlib.sha256(body).hexdigest()}
            self.draft["assets"].append(asset)
            return asset
        self.assertEqual(host, "api.github.com")
        if method == "GET":
            return [] if self.draft is None else [self.draft]
        if method == "POST":
            self.assertIsNone(self.draft)
            self.draft = {"id": 14, "assets": [], "html_url": "test", **json.loads(body)}
            self.assertTrue(self.draft["draft"])
        else:
            self.assertEqual((method, path), ("PATCH", f"{release.RELEASES}/14"))
            update = json.loads(body)
            self.assertEqual(update["tag_name"], self.env["RELEASE_TAG"])
            self.draft.update(update)
        return self.draft

    def test_verify_is_offline_and_rejects_extra_missing_or_changed_files(self):
        self.env.clear()
        self.run_command("verify")
        self.assertEqual(self.verify.call_count, 2)
        self.api.assert_not_called()
        extra = self.folder / "old.jar"
        extra.touch()
        with self.assertRaisesRegex(ValueError, "old.jar"):
            self.run_command("verify")
        extra.unlink()
        self.files[0].write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, release.SUMS):
            self.run_command("verify")
        self.files[0].unlink()
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.run_command("verify")

    def test_only_manual_main_runs_with_a_new_matching_tag_can_publish(self):
        for key, value in [("GITHUB_EVENT_NAME", "push"), ("GITHUB_EVENT_NAME", "pull_request"),
                           ("GITHUB_REF", "refs/heads/0.8.1/dev"), ("GITHUB_REPOSITORY", "fork/roads"),
                           ("RELEASE_TAG", "v0.8.2"), ("GITHUB_SHA", "different")]:
            with self.subTest(key=key), patch.dict(self.env, {key: value}), self.assertRaises(ValueError):
                self.run_command("check-tag")
        for version in ("0.7.2", "0.8.0", "0.8.0-rc.1"):
            with self.subTest(version=version), self.assertRaisesRegex(ValueError, "newer"):
                release.release_notes(version)
        self.git.return_value.returncode = 1
        with self.assertRaisesRegex(ValueError, "must point"):
            self.run_command("check-tag")
        self.git.return_value.returncode = 0
        (self.root / "CHANGELOG.md").write_text("## 0.8.0\nPrevious version")
        with self.assertRaisesRegex(ValueError, "CHANGELOG"):
            self.run_command("check-tag")
        self.api.assert_not_called()

    def test_catalog_check_only_reads_and_fails_before_creating_a_draft(self):
        self.run_command("check-curseforge")
        self.assertEqual([call.args[1:3] for call in self.api.call_args_list],
                         [("GET", "/api/game/version-types"), ("GET", "/api/game/versions")])
        self.run_command("verify")
        self.versions.append(self.versions[2])
        with self.assertRaisesRegex(ValueError, "NeoForge"):
            self.run_command("publish")
        self.versions.clear()
        with self.assertRaisesRegex(ValueError, "1.21.1"):
            self.run_command("publish")
        self.env.pop("CURSEFORGE_API_TOKEN")
        with self.assertRaisesRegex(ValueError, "CURSEFORGE_API_TOKEN"):
            self.run_command("check-curseforge")
        self.assertIsNone(self.draft)

    def test_release_uses_verified_files_and_only_the_current_changelog(self):
        with self.assertRaisesRegex(ValueError, release.SUMS):
            self.run_command("publish")
        self.run_command("verify")
        self.run_command("publish")
        self.assertFalse(self.draft["draft"])
        self.assertFalse(self.draft["prerelease"])
        self.assertEqual(self.draft["body"], "New roads.")
        self.assertEqual(len(self.draft["assets"]), 3)
        fabric, neo = self.uploads
        self.assertEqual(fabric["gameVersions"], [1, 2, 6, 4, 5])
        self.assertEqual(neo["gameVersions"], [1, 3, 6, 4, 5])
        required = [p["slug"] for p in fabric["relations"]["projects"] if p["type"] == "requiredDependency"]
        self.assertEqual(required, ["fabric-api"])
        self.assertTrue(all(p["type"] == "optionalDependency" for p in neo["relations"]["projects"]))
        self.assertIn({"slug": "terrafirmacraft", "type": "optionalDependency"}, neo["relations"]["projects"])
        self.assertEqual(neo["changelog"], "New roads.")
        self.assertEqual(neo["releaseType"], "release")
        with self.assertRaisesRegex(ValueError, "already"):
            self.run_command("publish")
        self.assertEqual(len(self.uploads), 2)

    def test_publish_one_jar_for_the_tested_patches_of_a_drop(self):
        self.table.write_text(json.dumps({"26.4": {"testedPatches": ["26.4.1"]}}))
        self.versions.extend([{"name": "26.4", "id": 10, "gameVersionTypeID": 1},
                              {"name": "26.4.1", "id": 11, "gameVersionTypeID": 1}])
        jars = {"one.jar": ("26.4", "fabric", 25)}
        self.assertEqual(release.curseforge_versions(jars), {"one.jar": [10, 2, 4, 5, 11]})
        self.versions.pop()
        with self.assertRaisesRegex(ValueError, "26.4.1"):
            release.curseforge_versions(jars)

    def test_filter_tags_by_category_and_allow_an_unlisted_java_version(self):
        self.versions.pop()
        self.versions.append({"name": "NeoForge", "id": 99, "gameVersionTypeID": 1})
        ids = release.curseforge_versions(release.targets("0.8.1"))
        self.assertEqual(ids[self.files[1].name], [1, 3, 4, 5])
        self.versions.pop(3)
        with self.assertRaisesRegex(ValueError, "Client"):
            self.run_command("check-curseforge")

    def test_links_match_the_loader_and_minecraft_release(self):
        def slugs(game, loader):
            projects = release.relations(game, loader)
            names = {p["slug"] for p in projects}
            self.assertEqual(len(names), len(projects))
            return names

        self.assertEqual(slugs("1.12.2", "forge"), set())
        self.assertEqual(slugs("1.12.2", "legacy-fabric"), set())
        self.assertEqual(slugs("1.16.5", "forge"), set())
        self.assertEqual(slugs("1.16.5", "fabric"), {"fabric-api"})
        self.assertIn("terrafirmacraft", slugs("1.20.1", "forge"))
        self.assertNotIn("terrafirmacraft", slugs("1.20.1", "fabric"))
        self.assertIn("repurposed-structures-fabric", slugs("1.20.1", "fabric"))
        self.assertIn("yungs-better-witch-huts-neoforge", slugs("1.21.1", "neoforge"))
        self.assertIn("yungs-better-witch-huts", slugs("26.3", "neoforge"))
        self.assertIn("via-romana", slugs("1.19.2", "forge"))
        self.assertNotIn("via-romana", slugs("1.19.2", "fabric"))

    def test_candidate_is_a_prerelease_on_both_sites(self):
        for file in self.files:
            file.unlink()
        self.prepare("0.8.1-rc.1")
        self.run_command("verify")
        self.run_command("publish")
        self.assertTrue(self.draft["prerelease"])
        self.assertEqual(self.uploads[0]["releaseType"], "beta")

    def test_retry_after_timeout_needs_confirmation_and_keeps_the_same_assets(self):
        self.run_command("verify")
        self.timeout = 2
        with self.assertRaises(TimeoutError):
            self.run_command("publish")
        self.assertTrue(self.draft["draft"])
        with self.assertRaisesRegex(ValueError, "Check .* on CurseForge"):
            self.run_command("publish")
        self.assertEqual(len(self.uploads), 2)
        self.draft["body"] = self.draft["body"].replace("PENDING", "2")
        with patch.dict(self.env, GITHUB_RUN_ID="28"), self.assertRaisesRegex(ValueError, "another build"):
            self.run_command("publish")
        with patch.dict(self.draft["assets"][0], digest="changed"), self.assertRaisesRegex(ValueError, "mismatched"):
            self.run_command("publish")
        self.run_command("publish")
        self.assertFalse(self.draft["draft"])
        self.assertEqual(len(self.uploads), 2)
        self.assertEqual(len(self.draft["assets"]), 3)

    def test_published_release_with_a_temporary_tag_blocks_a_second_upload(self):
        self.run_command("verify")
        self.run_command("publish")
        self.draft["tag_name"] = "untagged-12345"
        with self.assertRaisesRegex(ValueError, "already has a release"):
            self.run_command("publish")
        self.assertEqual(len(self.uploads), 2)

    def test_untagged_draft_keeps_the_existing_curseforge_uploads(self):
        self.run_command("verify")
        self.timeout = 2
        with self.assertRaises(TimeoutError):
            self.run_command("publish")
        self.draft["tag_name"] = "untagged-12345"
        with self.assertRaisesRegex(ValueError, "Check .* on CurseForge"):
            self.run_command("publish")
        self.draft["body"] = self.draft["body"].replace("PENDING", "2")
        self.run_command("publish")
        self.assertEqual(self.draft["tag_name"], "v0.8.1")
        self.assertFalse(self.draft["draft"])
        self.assertEqual(len(self.uploads), 2)

    def test_confirmed_failed_upload_can_be_retried_on_its_own(self):
        self.run_command("verify")
        self.timeout = 2
        with self.assertRaises(TimeoutError):
            self.run_command("publish")
        self.draft["body"] = self.draft["body"].replace("PENDING", "READY")
        self.run_command("publish")
        self.assertEqual([m["gameVersions"][1] for m in self.uploads], [2, 3, 3])
