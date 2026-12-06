#!/usr/bin/env python3
"""Verify restore arguments with a Docker stand-in; never runs a real restore."""

from hashlib import sha256
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest


ROOT = Path(__file__).resolve().parent
PIN = "ghcr.io/kovacdamjan/mybiz-synology-db@sha256:" + "1" * 64
IMAGE = "sha256:" + "2" * 64
FAKE_DOCKER = """#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
with open(os.environ['FAKE_DOCKER_LOG'], 'a') as log:
    log.write(json.dumps(args) + '\\n')
if args[:2] == ['image', 'inspect']:
    print(os.environ['FAKE_DB_ID'])
elif args[0] == 'run':
    print('disposable-restore')
elif args[0] == 'inspect':
    print('none')
elif args[0] == 'exec' and args[-1] == 'SHOW server_version_num':
    print(os.environ['FAKE_DB_VERSION'])
elif args[0] not in ('exec', 'rm'):
    sys.exit(1)
"""


class RestoreSelectionTests(unittest.TestCase):
    def rehearse(self, args, *, version="170009", corrupt=False, remote=False):
        with TemporaryDirectory() as work:
            path = Path(work)
            docker = path / "docker"
            docker.write_text(FAKE_DOCKER)
            docker.chmod(0o700)
            bundle = path / "backup"
            bundle.mkdir()
            payload = b"fictional dump"
            (bundle / "mybiz.dump").write_bytes(payload + (b"tamper" if corrupt else b""))
            (bundle / "mybiz.dump.sha256").write_text(sha256(payload).hexdigest() + "\n")
            (bundle / "metadata.txt").write_text("format=mybiz-postgres-custom-v1\npostgres_major=17\n")
            log = path / "calls"
            env = dict(os.environ, DOCKER_CONTEXT="", PATH=f"{work}:{os.environ['PATH']}",
                       DOCKER_HOST="ssh://example.invalid" if remote else "unix:///dummy.sock",
                       FAKE_DOCKER_LOG=str(log), FAKE_DB_VERSION=version, FAKE_DB_ID=IMAGE)
            result = subprocess.run(["sh", ROOT / "verify-restore.sh", bundle, *args], env=env,
                                    capture_output=True, text=True, timeout=10)
            return result, [json.loads(line) for line in log.read_text().splitlines()] if log.exists() else []

    def test_pinned_or_default_image_resolves_to_immutable_local_id(self):
        for args, reference in [([], "postgres:17-alpine"), (["--image", PIN], PIN),
                                (["--image", IMAGE], IMAGE)]:
            with self.subTest(reference=reference):
                result, calls = self.rehearse(args)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(calls[0], ["image", "inspect", "--format", "{{.Id}}", reference])
                run = calls[1]
                self.assertEqual(run[-1], IMAGE)
                self.assertIn("--pull=never", run)
                self.assertEqual(run[run.index("--network") + 1], "none")
                self.assertNotIn("-p", run)
                self.assertNotIn("-v", run)
                self.assertTrue(any("pg_restore" in call for call in calls))
                self.assertEqual(calls[-1], ["rm", "-fv", "disposable-restore"])

    def test_bad_image_corrupt_archive_and_remote_context_never_reach_docker(self):
        for args, options in [
                (["--image", "ghcr.io/kovacdamjan/mybiz-db:latest"], {}),
                (["--image", PIN.replace("kovacdamjan", "untrusted")], {}),
                (["--image", PIN + "\n"], {}),
                (["--image", PIN], {"corrupt": True}),
                (["--image", PIN], {"remote": True}),
        ]:
            result, calls = self.rehearse(args, **options)
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(calls, [])

    def test_wrong_server_major_is_rejected_before_streaming_the_dump(self):
        result, calls = self.rehearse(["--image", PIN], version="180000")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must be PostgreSQL 17", result.stderr)
        self.assertFalse(any("pg_restore" in call for call in calls))
        self.assertEqual(calls[-1], ["rm", "-fv", "disposable-restore"])


if __name__ == "__main__":
    unittest.main()
