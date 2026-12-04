#!/usr/bin/env python3
"""Prepare release metadata and sign opaque build outputs, never execute project code.

The credentialed caller must load this script and --source-root from a trusted,
immutable checkout, independently of the build artifact. Supported runner: Linux.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

GROUP = "io.github.robsonkades"
POM_MODULES = ("mohs-parent", "mohs-bom")
JAR_MODULES = ("mohs-api", "mohs-cron", "mohs-engine", "mohs-store-jdbc",
               "mohs-rest", "mohs-ui", "mohs-test", "mohs-spring-boot-starter")
REACTOR_MODULES = JAR_MODULES + ("mohs-bom", "mohs-demo", "mohs-benchmark")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
MAX_FILE = 100 * 1024 * 1024
MAX_TOTAL = 512 * 1024 * 1024
MAX_POM = 1024 * 1024
MAX_MANIFEST = 64 * 1024


class ReleaseError(ValueError):
    """A release input does not satisfy the trusted publication contract."""


def validate_version(version):
    if (not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?", version)
            or len(version) > 80 or "SNAPSHOT" in version.upper()):
        raise ReleaseError("Expected a release version such as 1.2.3 or 1.2.3-RC1; snapshots are forbidden")
    return version


def validate_sha(source_sha):
    if not re.fullmatch(r"[0-9a-f]{40}", source_sha):
        raise ReleaseError("Expected the independently supplied 40-character source commit SHA")


def checked_directory(directory):
    directory = Path(directory).absolute()
    for item in (directory, *directory.parents):
        mode = item.lstat().st_mode
        if stat.S_ISLNK(mode) or not stat.S_ISDIR(mode):
            raise ReleaseError("Directory must not contain symbolic links")
    return directory


def read_regular(file, limit):
    """No-follow regular-file read; never read devices, pipes, links or growing inputs."""
    file = Path(file)
    checked_directory(file.parent)
    if not hasattr(os, "O_NOFOLLOW"):
        raise ReleaseError("Release file validation requires Linux no-follow file opens")
    fd = os.open(file, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as stream:
        before = os.fstat(stream.fileno())
        if not stat.S_ISREG(before.st_mode) or before.st_nlink != 1 or not 0 < before.st_size <= limit:
            raise ReleaseError("Expected a nonempty, bounded regular file with one link")
        data = stream.read(limit + 1)
        after = os.fstat(stream.fileno())
        fields = ("st_dev", "st_ino", "st_size", "st_mtime_ns", "st_ctime_ns", "st_nlink")
        if len(data) != before.st_size or any(getattr(before, key) != getattr(after, key) for key in fields):
            raise ReleaseError("File changed while being read")
    return data


def pom_element(data):
    # ElementTree does not fetch external resources, but also reject DTD/entity
    # declarations so no internal entity expansion is accepted at this boundary.
    try:
        text = data.decode("utf-8")
    except UnicodeError as exc:
        raise ReleaseError("POMs must use UTF-8") from exc
    if "\0" in text or "<!DOCTYPE" in text.upper() or "<!ENTITY" in text.upper():
        raise ReleaseError("POM declarations of DTDs or entities are forbidden")
    try:
        root = ET.fromstring(text)
    except ET.ParseError as exc:
        raise ReleaseError("Invalid POM XML") from exc
    if root.tag != "{" + NS["m"] + "}project":
        raise ReleaseError("Expected a Maven project POM")
    return root


def value(element, name):
    return element.findtext("m:" + name, namespaces=NS)


def validate_pom(data, artifact, version):
    pom = pom_element(data)
    parent = pom.find("m:parent", NS)
    group = value(pom, "groupId")
    actual_version = value(pom, "version")
    if parent is not None:
        if (value(parent, "groupId"), value(parent, "artifactId"), value(parent, "version")) != (GROUP, "mohs-parent", version):
            raise ReleaseError("Unexpected release parent coordinates")
        group = group or value(parent, "groupId")
        actual_version = actual_version or value(parent, "version")
    if (group, value(pom, "artifactId"), actual_version) != (GROUP, artifact, version):
        raise ReleaseError("Unexpected release POM coordinates")
    packaging = value(pom, "packaging") or "jar"
    if packaging != ("pom" if artifact in POM_MODULES else "jar"):
        raise ReleaseError("Unexpected release packaging")


def pom_path(root, module):
    return root / ("pom.xml" if module == "mohs-parent" else module + "/pom.xml")


def release_poms(root, version):
    """Derive version-only edits without loading Maven, plugins or extensions."""
    validate_version(version)
    root = checked_directory(root)
    root_bytes = read_regular(root / "pom.xml", MAX_POM)
    root_pom = pom_element(root_bytes)
    old_version = value(root_pom, "version")
    if not old_version:
        raise ReleaseError("Parent POM must declare its version")
    modules = [e.text for e in root_pom.findall("m:modules/m:module", NS)]
    if len(modules) != len(REACTOR_MODULES) or set(modules) != set(REACTOR_MODULES):
        raise ReleaseError("Reactor module list differs from the reviewed release allowlist")
    result = {}
    for module in ("mohs-parent", *REACTOR_MODULES):
        file = pom_path(root, module)
        data = read_regular(file, MAX_POM)
        pom = pom_element(data)
        if value(pom, "artifactId") != module:
            raise ReleaseError("Unexpected module identity")
        owned_versions = []
        for node in pom.iter():
            if value(node, "groupId") == GROUP:
                version_node = node.find("m:version", NS)
                if version_node is not None and version_node.text == old_version:
                    owned_versions.append(version_node)
        pattern = rb"(<version>\s*)" + re.escape(old_version.encode("utf-8")) + rb"(\s*</version>)"
        matches = list(re.finditer(pattern, data))
        if not owned_versions or len(matches) != len(owned_versions):
            raise ReleaseError("Version edit would include a non-Mohs or unexpected version field")
        replacement = re.sub(pattern, lambda m: m[1] + version.encode("ascii") + m[2], data)
        validate_pom(replacement, module, version)
        result[module] = replacement
    return result


def prepare_version(root, version):
    root = checked_directory(root)
    poms = release_poms(root, version)  # Validate every POM before making any edit.
    for module, data in poms.items():
        pom_path(root, module).write_bytes(data)


def expected_files(version):
    validate_version(version)
    files = {}
    for module in POM_MODULES + JAR_MODULES:
        stem = module + "-" + version
        files[stem + ".pom"] = module
        if module in JAR_MODULES:
            for suffix in (".jar", "-sources.jar", "-javadoc.jar"):
                files[stem + suffix] = module
    return files


def exclusive_write(file, data):
    with Path(file).open("xb") as output:
        output.write(data)


def collect(root, version, source_sha, output):
    validate_sha(source_sha)
    root = checked_directory(root)
    poms = release_poms(root, version)
    output = Path(output).absolute()
    checked_directory(output.parent)
    output.mkdir()  # Refuse stale artifacts and existing destinations.
    manifest = {"schema": 1, "version": version, "source_sha": source_sha, "files": {}}
    total = 0
    for filename, module in expected_files(version).items():
        data = poms[module] if filename.endswith(".pom") else read_regular(root / module / "target" / filename, MAX_FILE)
        total += len(data)
        if total > MAX_TOTAL:
            raise ReleaseError("Release artifacts exceed the total size limit")
        exclusive_write(output / filename, data)
        manifest["files"][filename] = hashlib.sha256(data).hexdigest()
    exclusive_write(output / "manifest.json", (json.dumps(manifest, sort_keys=True, indent=2) + "\n").encode("utf-8"))


def unique_object(pairs):
    result = {}
    for key, item in pairs:
        if key in result:
            raise ReleaseError("Duplicate manifest key")
        result[key] = item
    return result


def validated_payload(input_dir, version, source_sha, source_root):
    validate_version(version)
    validate_sha(source_sha)
    input_dir = checked_directory(input_dir)
    try:
        manifest = json.loads(read_regular(input_dir / "manifest.json", MAX_MANIFEST), object_pairs_hook=unique_object)
    except (UnicodeError, json.JSONDecodeError) as exc:
        raise ReleaseError("Invalid release manifest") from exc
    if not isinstance(manifest, dict) or set(manifest) != {"schema", "version", "source_sha", "files"}:
        raise ReleaseError("Unexpected manifest shape")
    if type(manifest["schema"]) is not int or manifest["schema"] != 1 or manifest["version"] != version or manifest["source_sha"] != source_sha:
        raise ReleaseError("Release version or source identity does not match the trusted job")
    expected = expected_files(version)
    if not isinstance(manifest["files"], dict) or set(manifest["files"]) != set(expected):
        raise ReleaseError("Manifest must contain exactly the allowed release files")
    if {item.name for item in input_dir.iterdir()} != set(expected) | {"manifest.json"}:
        raise ReleaseError("Artifact directory contains missing or unexpected entries")
    trusted_poms = release_poms(source_root, version)
    payload = {}
    total = 0
    for filename, module in expected.items():
        digest = manifest["files"][filename]
        if not isinstance(digest, str) or not re.fullmatch(r"[0-9a-f]{64}", digest):
            raise ReleaseError("Invalid artifact digest")
        data = read_regular(input_dir / filename, MAX_POM if filename.endswith(".pom") else MAX_FILE)
        total += len(data)
        if total > MAX_TOTAL or hashlib.sha256(data).hexdigest() != digest:
            raise ReleaseError("Artifact size or digest check failed")
        if filename.endswith(".pom"):
            validate_pom(data, module, version)
            if data != trusted_poms[module]:
                raise ReleaseError("Build POM differs from the trusted version-only source")
        payload[filename] = data
    return payload


def gpg_sign(data):
    """Sign verified bytes with a system binary; never execute artifact metadata."""
    home = checked_directory(os.environ["GNUPGHOME"])
    passphrase = os.environ["MAVEN_GPG_PASSPHRASE"]
    if "\n" in passphrase or "\r" in passphrase:
        raise ReleaseError("GPG passphrase must be a single line")
    with tempfile.TemporaryDirectory(prefix="mohs-sign-") as temporary:
        artifact = Path(temporary) / "artifact"
        exclusive_write(artifact, data)
        result = subprocess.run(
            ["/usr/bin/gpg", "--no-options", "--homedir", str(home), "--batch", "--yes",
             "--pinentry-mode", "loopback", "--passphrase-fd", "0", "--armor",
             "--detach-sign", "--output", "-", str(artifact)],
            input=(passphrase + "\n").encode("utf-8"), capture_output=True, timeout=60,
            env={"PATH": "/usr/bin:/bin", "GNUPGHOME": str(home), "LANG": "C"}, check=False)
        if result.returncode != 0 or not 0 < len(result.stdout) <= 64 * 1024:
            raise ReleaseError("GPG signing failed; no bundle was published")
        return result.stdout


def bundle(input_dir, version, source_sha, source_root, output, signer=gpg_sign):
    payload = validated_payload(input_dir, version, source_sha, source_root)
    output = Path(output).absolute()
    checked_directory(output.parent)
    # Every file, hash and trusted POM is checked before signing begins.
    with output.open("xb") as stream, zipfile.ZipFile(stream, "w", compression=zipfile.ZIP_STORED) as archive:
        for filename, data in payload.items():
            module = expected_files(version)[filename]
            name = GROUP.replace(".", "/") + "/" + module + "/" + version + "/" + filename
            signature = signer(data)
            archive.writestr(name, data)
            archive.writestr(name + ".asc", signature)
            for algorithm in ("md5", "sha1", "sha256"):
                digest = hashlib.new(algorithm, data, usedforsecurity=False).hexdigest()
                archive.writestr(name + "." + algorithm, digest)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prepare = commands.add_parser("prepare-version")
    prepare.add_argument("--root", type=Path, required=True)
    prepare.add_argument("--version", required=True)
    gather = commands.add_parser("collect")
    gather.add_argument("--root", type=Path, required=True)
    gather.add_argument("--version", required=True)
    gather.add_argument("--source-sha", required=True)
    gather.add_argument("--output", type=Path, required=True)
    publish = commands.add_parser("bundle")
    publish.add_argument("--input", dest="input_dir", type=Path, required=True)
    publish.add_argument("--version", required=True)
    publish.add_argument("--source-sha", required=True)
    publish.add_argument("--source-root", type=Path, required=True)
    publish.add_argument("--output", type=Path, required=True)
    args = vars(parser.parse_args())
    command = args.pop("command")
    try:
        {"prepare-version": prepare_version, "collect": collect, "bundle": bundle}[command](**args)
    except (ReleaseError, OSError, KeyError, subprocess.SubprocessError) as exc:
        # Do not print attacker-controlled XML, artifact contents or credential values.
        parser.exit(1, "Release input or operation rejected (" + type(exc).__name__ + ").\n")


if __name__ == "__main__":
    main()
