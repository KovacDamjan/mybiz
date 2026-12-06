#!/usr/bin/env python3
"""Regressions for an offline candidate manifest; no registry, Docker or NAS."""

from copy import deepcopy
from hashlib import sha256
import json
from pathlib import Path
import re
import runpy
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile


SCRIPT = Path(__file__).with_name("build-portainer-candidate.py")
build = runpy.run_path(str(SCRIPT))["make_files"]


def fixture():
    def image(role, digit):
        return "ghcr.io/kovacdamjan/mybiz-" + role + "@sha256:" + digit * 64

    def revision(commit, run_id, backend, frontend):
        return {"commit": commit * 40, "ci_run_id": run_id, "platform": "linux/amd64",
                "images": {"db": image("db", "1"), "backend": image("backend", backend),
                           "frontend": image("frontend-loopback", frontend)}}

    candidate = revision("a", 100, "2", "3")
    previous = revision("b", 99, "4", "5")
    return {"candidate": candidate, "previous": previous,
            "observed_latest": {role: candidate["images"][role] for role in ("backend", "frontend")}}


class ReleaseCandidateTests(unittest.TestCase):
    def test_digest_topology_and_checksum_contract(self):
        data = fixture()
        raw = json.dumps(data).encode()
        files = build(raw)
        self.assertEqual(build(raw), files)
        self.assertEqual(json.loads(files["BUILD.json"])["scope"], "offline-candidate-not-authorized")
        for name in ("verify", "latest", "rollback"):
            compose = files[f"portainer.{name}.compose.yml"].decode()
            refs = re.findall(r"^    image: (\S+)$", compose, re.MULTILINE)
            self.assertIn("NOT AUTHORIZED FOR DEPLOYMENT", compose)
            revision = data["previous" if name == "rollback" else "candidate"]["images"]
            expected = list(revision.values())
            if name == "latest":
                expected[1:] = [ref.split("@")[0] + ":latest" for ref in expected[1:]]
            self.assertEqual(refs, expected)
            self.assertIn("subnet: 172.26.0.0/16", compose)
            self.assertIn("ipv4_address: 172.26.0.2", compose)
            self.assertIn("ip_range: 172.26.0.8/29", compose)
            self.assertEqual(compose.count("network_mode: service:db"), 2)
            self.assertNotIn("    ports:", compose)
            self.assertIn("name: ${MYBIZ_DB_VOLUME:-mybiz_data}" if name == "rollback" else
                          "name: mybiz_data", compose)
        checksums = {name: digest for digest, name in
                     (line.split() for line in files["SHA256SUMS"].decode().splitlines())}
        self.assertEqual(checksums, {name: sha256(value).hexdigest() for name, value in files.items()
                                    if name != "SHA256SUMS"})
        self.assertIn("BACKUP_RESTORE.md", checksums)
        self.assertIn("scripts/backup-database.sh", checksums)
        self.assertIn("scripts/verify-restore.sh", checksums)

    def test_rejects_mismatched_evidence_without_output(self):
        data = fixture()
        for path, invalid in (
            (("candidate", "platform"), "linux/arm64"),
            (("candidate", "ci_run_id"), True),
            (("candidate", "images", "backend"), "ghcr.io/another-owner/mybiz-backend@sha256:" + "2" * 64),
            (("candidate", "images", "db"), "ghcr.io/kovacdamjan/mybiz-db:latest"),
            (("previous", "images", "db"), "ghcr.io/kovacdamjan/mybiz-db@sha256:" + "7" * 64),
            (("previous", "commit"), data["candidate"]["commit"]),
            (("observed_latest", "frontend"), data["previous"]["images"]["frontend"]),
        ):
            changed = deepcopy(data)
            target = changed
            for key in path[:-1]:
                target = target[key]
            target[path[-1]] = invalid
            with self.subTest(path=path), self.assertRaises(ValueError):
                build(json.dumps(changed))
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            build(json.dumps(data)[:-1] + ', "observed_latest": {}}')
        with self.assertRaisesRegex(ValueError, "topology"):
            build(json.dumps(data), template=b"unreviewed Compose")
        with TemporaryDirectory() as work:
            manifest = Path(work) / "manifest.json"
            out = Path(work) / "output"
            manifest.write_text(json.dumps({**data, "secret": "not-allowed"}))
            result = subprocess.run([sys.executable, SCRIPT, manifest, out], capture_output=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(out.exists())
            manifest.write_text(json.dumps(data))
            subprocess.run([sys.executable, SCRIPT, manifest, out], capture_output=True, check=True)
            def file_bytes():
                return {p.relative_to(out).as_posix(): p.read_bytes() for p in out.rglob("*") if p.is_file()}

            before = file_bytes()
            self.assertEqual(before, build(json.dumps(data)))
            duplicate = subprocess.run([sys.executable, SCRIPT, manifest, out], capture_output=True)
            self.assertNotEqual(duplicate.returncode, 0)
            self.assertEqual(before, file_bytes())


    def test_empty_first_install_requires_explicit_mode_and_has_no_rollback(self):
        older = fixture()
        data = {**older, "previous": None}
        raw = json.dumps(data)
        with self.assertRaisesRegex(ValueError, "Upgrade requires"):
            build(raw)
        with self.assertRaisesRegex(ValueError, "no previous release"):
            build(json.dumps(older), first_install=True)

        files = build(raw, first_install=True)
        proof = json.loads(files["BUILD.json"])
        self.assertIsNone(proof["previous"])
        self.assertEqual(proof["deployment_case"], "empty-first-install")
        self.assertNotIn("portainer.rollback.compose.yml", files)
        self.assertNotIn(b"rollback.compose", files["SHA256SUMS"])
        for name in ("verify", "latest"):
            compose = files[f"portainer.{name}.compose.yml"]
            self.assertIn(b"name: mybiz_data", compose)
            self.assertIn(b"172.26.0.0/16", compose)

        with TemporaryDirectory() as work:
            folder = Path(work)
            evidence, output = folder / "evidence.json", folder / "candidate.zip"
            evidence.write_text(raw)
            command = [sys.executable, SCRIPT, evidence, output, "--zip"]
            self.assertNotEqual(subprocess.run(command, capture_output=True).returncode, 0)
            self.assertFalse(output.exists())
            subprocess.run(command + ["--first-install"], capture_output=True, check=True)
            self.assertNotEqual(subprocess.run(command + ["--verify"], capture_output=True).returncode, 0)
            subprocess.run(command + ["--verify", "--first-install"], capture_output=True, check=True)

    def test_existing_candidate_requires_exact_tree_and_independent_source(self):
        with TemporaryDirectory() as work:
            folder = Path(work)
            manifest, out = folder / "evidence.json", folder / "candidate"
            original = json.dumps(fixture())
            manifest.write_text(original)
            command = [sys.executable, SCRIPT, manifest, out]
            subprocess.run(command, capture_output=True, check=True)

            def verify(ok):
                result = subprocess.run(command + ["--verify"], capture_output=True)
                self.assertEqual(result.returncode == 0, ok, result.stderr)
                return result

            self.assertIn(b"registry access and deployment were not checked", verify(True).stdout)
            extra = out / ".env"
            extra.write_text("NOT_A_SECRET=synthetic")
            verify(False)
            extra.unlink()
            target = out / "scripts" / "verify-restore.sh"
            bytes_before = target.read_bytes()
            target.unlink()
            verify(False)
            same_bytes = folder / "same-bytes"
            same_bytes.write_bytes(bytes_before)
            target.symlink_to(same_bytes)
            verify(False)
            target.unlink()
            target.write_bytes(bytes_before)

            # A matching checksum written into the candidate is not enough.
            checksums = out / "SHA256SUMS"
            checksum_before = checksums.read_text()
            changed = bytes_before + b"\n# Unreviewed\n"
            target.write_bytes(changed)
            checksums.write_text(checksum_before.replace(sha256(bytes_before).hexdigest(),
                                                         sha256(changed).hexdigest()))
            verify(False)
            target.write_bytes(bytes_before)
            checksums.write_text(checksum_before)

            changed_evidence = fixture()
            changed_evidence["candidate"]["ci_run_id"] += 1
            manifest.write_text(json.dumps(changed_evidence))
            verify(False)
            manifest.write_text(original)
            verify(True)


    def test_candidate_zip_is_reproducible_private_and_verified_without_extraction(self):
        with TemporaryDirectory() as work:
            folder = Path(work)
            manifest, first, second = folder / "evidence.json", folder / "first.zip", folder / "second.zip"
            raw = json.dumps(fixture())
            manifest.write_text(raw)

            def run(path, *flags, ok=True):
                result = subprocess.run([sys.executable, SCRIPT, manifest, path, "--zip", *flags],
                                        capture_output=True)
                self.assertEqual(result.returncode == 0, ok, result.stderr)

            run(first)
            run(second)
            original = first.read_bytes()
            self.assertEqual(second.read_bytes(), original)
            self.assertEqual(first.stat().st_mode & 0o777, 0o600)
            with ZipFile(first) as archive:
                files = build(raw)
                self.assertEqual(archive.namelist(), sorted(files))
                self.assertEqual({name: archive.read(name) for name in archive.namelist()}, files)

            run(first, "--verify")
            run(first, ok=False)
            self.assertEqual(first.read_bytes(), original)

            # A different valid ZIP location may contain the same files,
            # but unknown trailing bytes are not part of this package.
            first.write_bytes(original + b"unexpected")
            run(first, "--verify", ok=False)
            self.assertEqual(first.read_bytes(), original + b"unexpected")
            link = folder / "link.zip"
            link.symlink_to(second)
            run(link, "--verify", ok=False)
            self.assertEqual(sorted(p.name for p in folder.iterdir()),
                             ["evidence.json", "first.zip", "link.zip", "second.zip"])


if __name__ == "__main__":
    unittest.main()
