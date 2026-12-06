#!/usr/bin/env python3
"""Prepare an offline, non-production GHCR handoff for review. No Docker or network."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import re


ROOT = Path(__file__).resolve().parents[1]
TEMPLATE = ROOT / "deploy/portainer.loopback.compose.yml"
TEMPLATE_SHA256 = "82366d903a1181f9787c9106d831274dd1370ef44cd3729da75d603dead99a68"
ROLES = ("db", "backend", "frontend")
APP_ROLES = ROLES[1:]
SUFFIXES = {"db": "db", "backend": "backend", "frontend": "frontend-loopback"}
GUIDE = ROOT / "docs/BACKUP_RESTORE.md"
BACKUP_TOOLS = ("backup-common.sh", "backup-database.sh", "check-restored-database.sql", "verify-restore.sh")


def exact_object(data, keys, label):
    if not isinstance(data, dict) or set(data) != set(keys):
        raise ValueError(f"{label} has unexpected or missing fields")


def unique_json_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate manifest field")
        result[key] = value
    return result


def pinned_repo(ref, role):
    suffix = SUFFIXES[role]
    pattern = rf"(ghcr\.io/kovacdamjan/mybiz-(?:[a-z0-9]+-)*{suffix})@sha256:[a-f0-9]{{64}}"
    if not isinstance(ref, str) or not re.fullmatch(pattern, ref):
        raise ValueError(f"{role} must use a pinned MyBiz GHCR image for that component")
    return ref.split("@", 1)[0]


def validate_revision(data, label):
    exact_object(data, ("commit", "ci_run_id", "platform", "images"), label)
    if not isinstance(data["commit"], str) or not re.fullmatch("[a-f0-9]{40}", data["commit"]):
        raise ValueError(f"{label} must name an exact source commit")
    if type(data["ci_run_id"]) is not int or data["ci_run_id"] < 1:
        raise ValueError(f"{label} must name a CI run")
    if data["platform"] != "linux/amd64":
        raise ValueError(f"{label} must use linux/amd64")
    exact_object(data["images"], ROLES, f"{label} images")
    return {role: pinned_repo(data["images"][role], role) for role in ROLES}


def make_files(raw, template=None, guide=None):
    evidence = json.loads(raw, object_pairs_hook=unique_json_fields)
    exact_object(evidence, ("candidate", "previous", "observed_latest"), "manifest")
    candidate, previous = evidence["candidate"], evidence["previous"]
    repos = validate_revision(candidate, "candidate")
    validate_revision(previous, "previous")
    if candidate["commit"] == previous["commit"]:
        raise ValueError("Expected distinct candidate and rollback commits")
    if candidate["images"]["db"].rsplit("@", 1)[1] != previous["images"]["db"].rsplit("@", 1)[1]:
        raise ValueError("PostgreSQL change requires a separate migration package")
    latest = evidence["observed_latest"]
    exact_object(latest, APP_ROLES, "observed latest aliases")
    for role in APP_ROLES:
        if latest[role] != candidate["images"][role]:
            raise ValueError(f"{role} latest evidence differs from the candidate pin")

    template = TEMPLATE.read_bytes() if template is None else template
    if sha256(template).hexdigest() != TEMPLATE_SHA256:
        raise ValueError("The reviewed Synology Compose changed; validate the topology before updating this pin")
    base = template.decode("utf-8")
    image_line = re.compile(r"^    image: [^\n]+$", re.MULTILINE)
    if len(image_line.findall(base)) != len(ROLES):
        raise ValueError("Expected three image slots in the reviewed Compose")

    def compose(images, *, rollback=False):
        items = iter(ROLES)
        body = image_line.sub(lambda _: f"    image: {images[next(items)]}", base)
        for key, fixed in (("MYBIZ_LOOPBACK_IP", "172.26.0.2"),
                           ("MYBIZ_LOOPBACK_SUBNET", "172.26.0.0/16"),
                           ("MYBIZ_LOOPBACK_DYNAMIC_RANGE", "172.26.0.8/29")):
            body = body.replace("${" + key + ":-" + fixed + "}", fixed)
        if not rollback:
            body = body.replace("${MYBIZ_DB_VOLUME:-mybiz_data}", "mybiz_data")
        return ("# OFFLINE RELEASE CANDIDATE. NOT AUTHORIZED FOR DEPLOYMENT.\n"
                + body[body.index("services:\n"):]).encode("utf-8")

    deploy_images = {**candidate["images"], **{role: repos[role] + ":latest" for role in APP_ROLES}}
    manifest = {
        "scope": "offline-candidate-not-authorized",
        "template_sha256": TEMPLATE_SHA256,
        "synology": {"subnet": "172.26.0.0/16", "http_target": "172.26.0.2:8080", "volume": "mybiz_data"},
        **evidence,
    }
    files = {
        "BUILD.json": (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("utf-8"),
        "portainer.verify.compose.yml": compose(candidate["images"]),
        "portainer.latest.compose.yml": compose(deploy_images),
        "portainer.rollback.compose.yml": compose(previous["images"], rollback=True),
        "BACKUP_RESTORE.md": GUIDE.read_bytes() if guide is None else guide,
    }
    files.update({f"scripts/{name}": (ROOT / "scripts" / name).read_bytes() for name in BACKUP_TOOLS})
    files["SHA256SUMS"] = "".join(
        f"{sha256(payload).hexdigest()}  {name}\n" for name, payload in sorted(files.items())
    ).encode("ascii")
    return files


def verify_files(root, expected):
    """Match the exact generated tree and bytes, without trusting its own checksum file."""
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Expected a candidate directory, not a symlink")
    directories = {root: set()}
    for name in expected:
        path = root / name
        directories.setdefault(path.parent, set()).add(path.name)
        parent = path.parent
        while parent != root:
            directories.setdefault(parent.parent, set()).add(parent.name)
            parent = parent.parent
    for directory, names in directories.items():
        if directory.is_symlink() or not directory.is_dir():
            raise ValueError(f"Expected a real directory: {directory.name}")
        if {path.name for path in directory.iterdir()} != names:
            raise ValueError(f"Unexpected or missing candidate entries in {directory.name}")
    for name, payload in expected.items():
        path = root / name
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"Expected a regular file: {name}")
        with path.open("rb") as candidate:
            if candidate.read(len(payload) + 1) != payload:
                raise ValueError(f"Candidate differs from the checked source and evidence: {name}")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("manifest", type=Path, help="Local candidate/previous image evidence, without credentials")
    p.add_argument("output", type=Path, help="New candidate directory, or existing directory with --verify")
    p.add_argument("--verify", action="store_true", help="Compare the existing directory with this local checkout and evidence")
    args = p.parse_args()
    try:
        with args.manifest.open("rb") as source:
            raw = source.read(16385)
        if len(raw) > 16384:
            raise ValueError("Manifest is too large")
        files = make_files(raw)
        if args.verify:
            verify_files(args.output, files)
            print("Offline candidate matches this checkout and evidence; registry access and deployment were not checked.")
            return
        args.output.mkdir(mode=0o700)
        for name, payload in files.items():
            path = args.output / name
            path.parent.mkdir(exist_ok=True, mode=0o700)
            with path.open("xb") as target:
                target.write(payload)
    except (ValueError, OSError) as exc:
        p.exit(1, f"Candidate check failed: {exc}\n" if args.verify else f"Candidate not prepared: {exc}\n")
    print("Prepared offline candidate only; registry access and deployment were not checked.")


if __name__ == "__main__":
    main()
