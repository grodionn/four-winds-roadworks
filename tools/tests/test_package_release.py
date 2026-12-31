"""Check that CI and packaging see every loader project, including older Java toolchains."""

import json
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from unittest.mock import patch

import package_release as release


class ReleaseChecks(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        change = patch.object(release, "ROOT", self.root)
        change.start()
        self.addCleanup(change.stop)
        config = {"1.16.5": {"java": 8, "jdk": 21, "wrapper": "gradlew", "loaders": {"forge": []}}}
        (self.root / "gradle").mkdir()
        (self.root / "gradle/targets.json").write_text(json.dumps(config), encoding="utf-8")
        self.project = self.root / "loaders/forge/1.16.5"

    def test_missing_project_must_not_shrink_the_release(self):
        with self.assertRaisesRegex(ValueError, "loaders/forge/1.16.5"):
            release.builds()

    def test_no_duplicate_or_cross_drop_patch_labels(self):
        for invalid in [["26.5.1"], ["26.4.1", "26.4.1"], ["26.4.0"], ["26.4.1.1"]]:
            with self.subTest(invalid=invalid), self.assertRaisesRegex(ValueError, "patch"):
                (self.root / "gradle/targets.json").write_text(json.dumps({"26.4": {"testedPatches": invalid}}))
                release.version_table()

    def test_unlisted_project_must_not_be_skipped(self):
        for project in [self.project, self.root / "loaders/fabric/1.16.5"]:
            project.mkdir(parents=True)
            (project / "build.gradle").touch()
        with self.assertRaisesRegex(ValueError, "loaders/fabric/1.16.5"):
            release.builds()

    def test_java_8_build_installs_the_compiler_before_the_gradle_jdk(self):
        self.project.mkdir(parents=True)
        (self.project / "build.gradle").touch()
        build = release.builds()[self.project]
        self.assertEqual(build["java"], 8)
        self.assertEqual(build["jdks"].splitlines(), ["8", "17", "21"])
        self.assertEqual(build["project"], "loaders/forge/1.16.5")

    def test_classic_loaders_need_different_gradle_jdks(self):
        config = {"1.12.2": {"java": 8, "jdk": 21, "wrapper": "gradlew", "loaders": {"forge": [], "legacy-fabric": []},
                             "overrides": {"forge": {"jdk": 8, "wrapper": "gradle/4/gradlew"}}}}
        (self.root / "gradle/targets.json").write_text(json.dumps(config), encoding="utf-8")
        for loader in config["1.12.2"]["loaders"]:
            path = self.root / "loaders" / loader / "1.12.2"
            path.mkdir(parents=True)
            (path / "build.gradle").touch()
        targets = {entry["loader"]: entry for entry in release.builds().values()}
        self.assertEqual((targets["forge"]["wrapper"], targets["forge"]["jdks"]), ("gradle/4/gradlew", "8"))
        self.assertEqual(targets["legacy-fabric"]["jdks"].splitlines(), ["8", "21"])

    def test_packaging_rejects_duplicate_resources_and_compile_only_interfaces(self):
        jar = self.root / "candidate.jar"
        for entry, reason in [("pack.mcmeta", "duplicate"), ("com/terraformersmc/modmenu/api/ModMenuApi.class", "Mod Menu")]:
            with self.subTest(entry=entry):
                with zipfile.ZipFile(jar, "w") as archive:
                    archive.writestr("pack.mcmeta", b"first")
                    with warnings.catch_warnings():
                        warnings.filterwarnings("ignore", message="Duplicate name")
                        archive.writestr(entry, b"second")
                with self.assertRaisesRegex(ValueError, reason):
                    release.verify(jar, "forge", "1.16.5", "0.8.0+mc1.16.5")
