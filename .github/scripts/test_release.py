#!/usr/bin/env python3
"""Offline release-boundary regressions; no Maven, credentials or network used."""

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location("release", Path(__file__).with_name("release.py"))
release = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(release)

VERSION = "1.2.3-RC1"
SHA = "a" * 40
OLD = "0.0.1-SNAPSHOT"


def fixture_pom(module):
    parent = (f"<groupId>{release.GROUP}</groupId><version>{OLD}</version>"
              if module in release.POM_MODULES else
              f"<parent><groupId>{release.GROUP}</groupId><artifactId>mohs-parent</artifactId>"
              f"<version>{OLD}</version></parent>")
    modules = ("<modules>" + "".join(f"<module>{m}</module>" for m in release.REACTOR_MODULES) + "</modules>"
               if module == "mohs-parent" else "")
    packaging = "pom" if module in release.POM_MODULES else "jar"
    return (f'<project xmlns="{release.NS["m"]}"><modelVersion>4.0.0</modelVersion>'
            f"{parent}<artifactId>{module}</artifactId><packaging>{packaging}</packaging>{modules}"
            "<!-- preserve this comment and all unrelated build configuration -->"
            "<properties><external.version>7.8.9</external.version></properties></project>\n").encode()


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="mohs-release-test-")
        self.addCleanup(self.temporary.cleanup)
        self.base = Path(self.temporary.name)
        self.source = self.base / "source"
        self.source.mkdir()
        for module in ("mohs-parent", *release.REACTOR_MODULES):
            file = release.pom_path(self.source, module)
            file.parent.mkdir(exist_ok=True)
            file.write_bytes(fixture_pom(module))
        for filename, module in release.expected_files(VERSION).items():
            if filename.endswith(".jar"):
                target = self.source / module / "target"
                target.mkdir(exist_ok=True)
                (target / filename).write_bytes(b"opaque artifact bytes: " + filename.encode())
        # A test jar exists in the build but must never cross the release boundary.
        (self.source / "mohs-store-jdbc/target" / f"mohs-store-jdbc-{VERSION}-tests.jar").write_bytes(b"test-only")
        self.payload = self.base / "payload"
        release.collect(self.source, VERSION, SHA, self.payload)

    def rewrite_manifest(self, change):
        file = self.payload / "manifest.json"
        manifest = json.loads(file.read_bytes())
        change(manifest)
        file.write_text(json.dumps(manifest), encoding="utf-8")

    def validate(self):
        return release.validated_payload(self.payload, VERSION, SHA, self.source)

    def test_version_only_edits_cover_parentless_bom_and_all_reactor_modules(self):
        before = {m: release.pom_path(self.source, m).read_bytes()
                  for m in ("mohs-parent", *release.REACTOR_MODULES)}
        release.prepare_version(self.source, VERSION)
        for module, data in before.items():
            self.assertEqual(data.replace(OLD.encode(), VERSION.encode()), release.pom_path(self.source, module).read_bytes())
        self.assertEqual(34, len(self.validate()))

    def test_accepts_already_prepared_trusted_source(self):
        first = release.release_poms(self.source, VERSION)
        release.prepare_version(self.source, VERSION)
        self.assertEqual(first, release.release_poms(self.source, VERSION))

    def test_rejects_snapshot_and_argument_or_path_injection_versions(self):
        for version in ("1.2.3-SNAPSHOT", "1.2.3-snapshot", "../1.2.3", "1.2.3;echo bad", "1.2.3\n", "-1.2.3", "1.2.3-", "1.2.3-" + "a" * 90):
            with self.subTest(version=version), self.assertRaises(release.ReleaseError):
                release.validate_version(version)

    def test_no_partial_pom_edits_when_module_validation_fails(self):
        original = (self.source / "pom.xml").read_bytes()
        bad = self.source / "mohs-bom/pom.xml"
        bad.write_bytes(b"invalid XML")
        with self.assertRaises(release.ReleaseError):
            release.prepare_version(self.source, VERSION)
        self.assertEqual(original, (self.source / "pom.xml").read_bytes())

    def test_rejects_unreviewed_reactor_module(self):
        file = self.source / "pom.xml"
        file.write_bytes(file.read_bytes().replace(b"</modules>", b"<module>../untrusted</module></modules>"))
        with self.assertRaises(release.ReleaseError):
            release.release_poms(self.source, VERSION)

    def test_build_pom_mutation_is_rejected_even_with_matching_manifest_hash(self):
        filename = f"mohs-parent-{VERSION}.pom"
        file = self.payload / filename
        file.write_bytes(file.read_bytes().replace(b"</project>", b"<build><plugins>marker</plugins></build></project>"))
        self.rewrite_manifest(lambda m: m["files"].update({filename: hashlib.sha256(file.read_bytes()).hexdigest()}))
        signer = unittest.mock.Mock(return_value=b"signature")
        with self.assertRaisesRegex(release.ReleaseError, "trusted version-only"):
            release.bundle(self.payload, VERSION, SHA, self.source, self.base / "rejected.zip", signer=signer)
        signer.assert_not_called()
        self.assertFalse((self.base / "rejected.zip").exists())

    def test_source_identity_is_bound_independently_of_build_manifest(self):
        self.rewrite_manifest(lambda m: m.update(source_sha="b" * 40))
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_content_digest_mismatch(self):
        (self.payload / f"mohs-api-{VERSION}.jar").write_bytes(b"different bytes")
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_manifest_requires_exact_allowlist_and_no_path_traversal(self):
        self.rewrite_manifest(lambda m: m["files"].update({"../outside": "0" * 64}))
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_extra_directory_or_script_is_rejected(self):
        (self.payload / "run.py").write_text("raise RuntimeError('must not execute')")
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_missing_artifact_is_rejected(self):
        (self.payload / f"mohs-api-{VERSION}.jar").unlink()
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_duplicate_json_fields_are_rejected(self):
        file = self.payload / "manifest.json"
        file.write_bytes(file.read_bytes().replace(b'"schema": 1', b'"schema": 1, "schema": 1'))
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_symlink_and_hardlink_artifacts_are_rejected(self):
        filename = self.payload / f"mohs-api-{VERSION}.jar"
        outside = self.base / "outside.jar"
        outside.write_bytes(filename.read_bytes())
        filename.unlink()
        filename.symlink_to(outside)
        with self.assertRaises((OSError, release.ReleaseError)):
            self.validate()
        filename.unlink()
        os.link(outside, filename)
        with self.assertRaises(release.ReleaseError):
            self.validate()

    def test_symlink_parent_directory_is_rejected(self):
        alias = self.base / "alias"
        alias.symlink_to(self.payload, target_is_directory=True)
        with self.assertRaises(release.ReleaseError):
            release.validated_payload(alias, VERSION, SHA, self.source)

    def test_per_file_and_total_size_limits(self):
        with patch.object(release, "MAX_FILE", 2), self.assertRaises(release.ReleaseError):
            self.validate()
        with patch.object(release, "MAX_TOTAL", 10), self.assertRaises(release.ReleaseError):
            self.validate()

    def test_rejects_dtd_in_utf8_and_utf16(self):
        xml = '<!DOCTYPE project [<!ENTITY x "expanded">]><project xmlns="' + release.NS["m"] + '">&x;</project>'
        for encoding in ("utf-8", "utf-16", "utf-16-le"):
            with self.subTest(encoding=encoding), self.assertRaises(release.ReleaseError):
                release.pom_element(xml.encode(encoding))

    def test_bundle_uses_maven_layout_and_signs_opaque_bytes_without_execution(self):
        output = self.base / "bundle.zip"
        signer = unittest.mock.Mock(side_effect=lambda data: b"signature:" + hashlib.sha256(data).digest())
        with patch.object(release.subprocess, "run", side_effect=AssertionError("No subprocess may run in this fixture")):
            release.bundle(self.payload, VERSION, SHA, self.source, output, signer=signer)
        self.assertEqual(34, signer.call_count)
        with zipfile.ZipFile(output) as archive:
            self.assertEqual(34 * 5, len(archive.namelist()))
            self.assertFalse(any("tests.jar" in name or "mohs-demo" in name or "mohs-benchmark" in name for name in archive.namelist()))
            name = f"io/github/robsonkades/mohs-api/{VERSION}/mohs-api-{VERSION}.jar"
            data = archive.read(name)
            self.assertEqual(hashlib.md5(data).hexdigest().encode(), archive.read(name + ".md5"))
            self.assertEqual(hashlib.sha1(data).hexdigest().encode(), archive.read(name + ".sha1"))
            self.assertEqual(hashlib.sha256(data).hexdigest().encode(), archive.read(name + ".sha256"))
            self.assertTrue(archive.read(name + ".asc").startswith(b"signature:"))

    def test_existing_outputs_are_not_overwritten(self):
        with self.assertRaises(FileExistsError):
            release.collect(self.source, VERSION, SHA, self.payload)
        output = self.base / "existing.zip"
        output.write_bytes(b"preserve")
        with self.assertRaises(FileExistsError):
            release.bundle(self.payload, VERSION, SHA, self.source, output, signer=lambda _: b"sig")
        self.assertEqual(b"preserve", output.read_bytes())

    def test_signer_uses_fixed_binary_stdin_passphrase_and_minimal_environment(self):
        home = self.base / "keyring"
        home.mkdir()
        completed = release.subprocess.CompletedProcess([], 0, stdout=b"armored signature", stderr=b"")
        with patch.dict(os.environ, {"GNUPGHOME": str(home), "MAVEN_GPG_PASSPHRASE": "dummy-passphrase",
                                    "CENTRAL_PASSWORD": "must-not-be-inherited"}), \
                patch.object(release.subprocess, "run", return_value=completed) as invoked:
            self.assertEqual(b"armored signature", release.gpg_sign(b"opaque jar"))
        args, kwargs = invoked.call_args
        self.assertEqual("/usr/bin/gpg", args[0][0])
        self.assertIn("--no-options", args[0])
        self.assertEqual("0", args[0][args[0].index("--passphrase-fd") + 1])
        self.assertNotIn("dummy-passphrase", args[0])
        self.assertEqual(b"dummy-passphrase\n", kwargs["input"])
        self.assertEqual({"PATH", "GNUPGHOME", "LANG"}, set(kwargs["env"]))
        self.assertEqual(60, kwargs["timeout"])
        self.assertNotIn("shell", kwargs)

    def test_signing_failure_is_not_treated_as_a_signature(self):
        home = self.base / "keyring"
        home.mkdir()
        failed = release.subprocess.CompletedProcess([], 1, stdout=b"", stderr=b"no signing key")
        with patch.dict(os.environ, {"GNUPGHOME": str(home), "MAVEN_GPG_PASSPHRASE": "dummy"}), \
                patch.object(release.subprocess, "run", return_value=failed), self.assertRaises(release.ReleaseError):
            release.gpg_sign(b"opaque jar")


if __name__ == "__main__":
    unittest.main()
