#!/usr/bin/env python3
"""Read-only preflight for the approved single-stack Synology topology.

Never print Docker inspection JSON, environment values, account names or SQL
records. It checks declared release digests and local runtime configuration,
not an actual end-to-end TLS/backup/filing acceptance.
"""
import argparse
import base64
import binascii
import json
import os
import re
import subprocess
import sys
import time

DIGEST = re.compile(r"sha256:[a-f0-9]{64}\Z")
CONTAINER = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.-]*\Z")
SERVICES = ("db", "backend", "frontend", "partner-directory")


class PreflightError(Exception):
    pass


def docker(*args):
    try:
        # Docker can echo confidential runtime config in error text. Never relay it.
        p = subprocess.run(["docker", *args], stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE, text=True, timeout=30, check=False)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise PreflightError("Docker is not available or did not respond.") from exc
    if p.returncode:
        raise PreflightError("A required read-only Docker check failed.")
    return p.stdout.strip()


def inspect(kind, value):
    try:
        items = json.loads(docker("inspect", "--type", kind, value))
        if not isinstance(items, list) or len(items) != 1 or not isinstance(items[0], dict):
            raise ValueError()
        return items[0]
    except (ValueError, TypeError) as exc:
        raise PreflightError("Docker returned unexpected inspection data.") from exc


def local_only():
    context = os.environ.get("DOCKER_CONTEXT")
    if context or not os.environ.get("DOCKER_HOST"):
        context = context or docker("context", "show")
        endpoint = docker("context", "inspect", "--format",
                          '{{(index .Endpoints "docker").Host}}', context)
    else:
        endpoint = os.environ["DOCKER_HOST"]
    if not endpoint.startswith("unix:///"):
        raise PreflightError("Only a local Docker Unix socket is supported.")


def env(container):
    return dict(v.split("=", 1) for v in container["Config"].get("Env", []) if "=" in v)


def valid_totp(value):
    try:
        return len(base64.b64decode(value, validate=True)) == 32
    except (ValueError, binascii.Error):
        return False


def mount(container, target):
    matches = [m for m in container.get("Mounts", []) if m.get("Destination") == target]
    return matches[0] if len(matches) == 1 else {}


def has_published_ports(container):
    return any((container["HostConfig"].get("PortBindings") or {}).values()) or any(
        (container.get("NetworkSettings", {}).get("Ports") or {}).values())


def matches_image(image, digest):
    return (
        image.get("Architecture") == "amd64" and image.get("Os") == "linux"
        and any(r.rsplit("@", 1)[-1] == digest for r in image.get("RepoDigests") or [])
    )


def evaluate(containers, images, networks, expected, actual_db_listen, owner_ready, directory_age, db_volume="mybiz_data"):
    """Return labels and Booleans only; no raw identifiers or configuration."""
    db, back, front, directory = (containers[k] for k in SERVICES)
    be = env(back)
    de = env(db)
    private = db.get("NetworkSettings", {}).get("Networks") or {}
    feed = directory.get("NetworkSettings", {}).get("Networks") or {}
    db_mount = mount(db, "/var/lib/postgresql/data")
    back_feed = mount(back, "/app/partner-directory")
    writer_feed = mount(directory, "/app/partner-directory")
    backend_mode = back["HostConfig"].get("NetworkMode")
    frontend_mode = front["HostConfig"].get("NetworkMode")
    checks = [
        ("Four intended Compose services running", all(c["State"].get("Running") for c in containers.values())),
        ("Database and frontend healthy", all(c["State"].get("Health", {}).get("Status") == "healthy" for c in (db, front))),
        ("Exact PostgreSQL, backend, frontend and directory image digests", all(
            matches_image(images[name], expected["backend" if name == "partner-directory" else name])
            for name in SERVICES)),
        ("No published ports", not any(has_published_ports(c) for c in containers.values())),
        ("Database uses only one internal Docker network", len(private) == 1 and all(
            networks[n].get("Internal") is True for n in private)),
        ("Backend and frontend share the database network namespace",
         backend_mode == frontend_mode == "container:" + db["Id"]),
        ("Directory updater isolated on its own external bridge",
         len(feed) == 1 and not (set(private) & set(feed)) and all(
             networks[n].get("Internal") is False and networks[n].get("Driver") == "bridge" for n in feed)),
        ("PostgreSQL actually listens on loopback only", actual_db_listen == "127.0.0.1"),
        ("Backend binds to loopback", be.get("SERVER_ADDRESS") == "127.0.0.1" and be.get("SERVER_PORT") == "8081"),
        ("Database persistent named volume", db_mount.get("Type") == "volume" and db_mount.get("Name") == db_volume and db_mount.get("RW") is True),
        ("Directory volume is read-only for backend and writable only by updater",
         back_feed.get("Type") == writer_feed.get("Type") == "volume" and bool(back_feed.get("Name"))
         and back_feed.get("Name") == writer_feed.get("Name") and back_feed.get("RW") is False and writer_feed.get("RW") is True),
        ("Directory updater root filesystem is read-only", directory["HostConfig"].get("ReadonlyRootfs") is True),
        ("Secure session cookies enabled", be.get("MYBIZ_SECURE_COOKIE") == "true"),
        ("TEST issuance disabled", be.get("MYBIZ_TEST_ISSUANCE", "false") == "false"),
        ("Synthetic reset token absent", not be.get("MYBIZ_SYNTHETIC_RESET_TOKEN")),
        ("Initial bootstrap credentials removed", not any(be.get(k) for k in (
            "MYBIZ_OWNER_USERNAME", "MYBIZ_OWNER_PASSWORD", "MYBIZ_ORGANIZATION_NAME"))),
        ("Database credentials configured consistently", bool(de.get("POSTGRES_PASSWORD")) and
         de.get("POSTGRES_PASSWORD") == be.get("DB_PASSWORD")),
        ("MFA key format valid (32 bytes)", valid_totp(be.get("MYBIZ_TOTP_KEY", ""))),
        ("Exactly one enabled owner enrolled in MFA with a recovery code", owner_ready),
        ("FURS directory index exists and is not older than 48 hours", directory_age is not None and -60 <= directory_age <= 48 * 3600),
    ]
    return [(label, bool(ok)) for label, ok in checks]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("db_container", help="Confirmed existing MyBiz Compose DB container name/ID")
    parser.add_argument("--db-volume", default="mybiz_data", help="Confirmed persistent PostgreSQL volume name")
    for name in ("db", "backend", "frontend"):
        parser.add_argument("--" + name + "-digest", required=True, help="Verified release manifest sha256 digest")
    opts = parser.parse_args()
    expected = {name: getattr(opts, name + "_digest") for name in ("db", "backend", "frontend")}
    if not CONTAINER.fullmatch(opts.db_container) or not CONTAINER.fullmatch(opts.db_volume) or not all(DIGEST.fullmatch(v) for v in expected.values()):
        parser.error("Provide the confirmed container identifier and lowercase manifest digests.")
    try:
        local_only()
        db = inspect("container", opts.db_container)
        labels = db["Config"]["Labels"]
        project = labels.get("com.docker.compose.project")
        if not project or labels.get("com.docker.compose.service") != "db":
            raise PreflightError("Selected container is not a Compose database service.")
        containers = {}
        for service in SERVICES:
            ids = docker("ps", "-aq", "--no-trunc", "--filter", "label=com.docker.compose.project=" + project,
                         "--filter", "label=com.docker.compose.service=" + service).splitlines()
            if len(ids) != 1:
                raise PreflightError("Expected exactly one container for each MyBiz Compose service.")
            container = inspect("container", ids[0])
            service_labels = container["Config"]["Labels"]
            if service_labels.get("com.docker.compose.project") != project or service_labels.get("com.docker.compose.service") != service:
                raise PreflightError("Compose project/service verification failed.")
            containers[service] = container
        if containers["db"]["Id"] != db["Id"]:
            raise PreflightError("Selected database container changed during inspection.")
        images = {name: inspect("image", c["Image"]) for name, c in containers.items()}
        names = {n for c in containers.values() for n in (c["NetworkSettings"].get("Networks") or {})}
        networks = {n: inspect("network", n) for n in names}
        # Only read fixed PostgreSQL settings and boolean owner state; SQL does not mutate data.
        def db_query(sql):
            return docker("exec", db["Id"], "psql", "-X", "-qw", "-U", "mybiz", "-d", "mybiz",
                          "-v", "ON_ERROR_STOP=1", "-Atc", sql)
        listen = db_query("SHOW listen_addresses")
        owner_ready = db_query("""SELECT count(*)=1 AND coalesce(bool_and(
            EXISTS(SELECT 1 FROM user_second_factors f WHERE f.user_id=u.id)
            AND EXISTS(SELECT 1 FROM user_mfa_recovery_codes r WHERE r.user_id=u.id AND r.used_at IS NULL)
            ),false) FROM users u JOIN memberships m ON m.user_id=u.id
            WHERE u.enabled AND m.role='OWNER'""") == "t"
        try:
            modified = docker("exec", containers["backend"]["Id"], "stat", "-c", "%Y",
                              "/app/partner-directory/index.tsv")
            age = time.time() - int(modified)
        except (PreflightError, ValueError):
            age = None
        checks = evaluate(containers, images, networks, expected, listen, owner_ready, age, opts.db_volume)
    except (PreflightError, KeyError, TypeError, ValueError, AttributeError) as exc:
        # No raw exception values: malformed inspect data may include passwords.
        print("FAIL: " + (str(exc) if isinstance(exc, PreflightError) else "Unexpected container configuration; verify the stack manually."), file=sys.stderr)
        return 2
    for label, ok in checks:
        print(("PASS: " if ok else "FAIL: ") + label)
    print("Manual checks still required: private HTTPS login/logout and MFA, encrypted off-device backup and restore, reboot persistence, legal and business acceptance.")
    return 0 if all(ok for _, ok in checks) else 1


if __name__ == "__main__":
    sys.exit(main())
