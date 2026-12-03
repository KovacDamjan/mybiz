#!/bin/sh
# Rehearsal only. No options or environment variables can select a target database.
set -eu
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
[ "$#" -eq 1 ] || die 'Usage: sh scripts/verify-restore.sh TRUSTED_BACKUP_DIRECTORY'
# Verify before doing anything with Docker. Use only a trusted MyBiz dump.
verify_bundle "$1"
require_local_docker
archive="$1/mybiz.dump"

container=
cleanup_restore() {
    if [ -n "$container" ]; then
        docker rm -fv "$container" >/dev/null 2>&1 || true
    fi
}
trap cleanup_restore EXIT
trap 'exit 1' HUP INT TERM
# This container has no networking, exposed ports, host bind mounts or NAS
# credentials. The image's automatically created data volume is removed with it.
container=$(docker run --pull=never --rm -d --network none \
    --label mybiz.purpose=restore-rehearsal \
    -e POSTGRES_DB=mybiz -e POSTGRES_USER=mybiz -e POSTGRES_HOST_AUTH_METHOD=trust postgres:17-alpine) \
    || die 'Could not start the disposable PostgreSQL 17 container.'
[ "$(docker inspect --format '{{.HostConfig.NetworkMode}}' "$container")" = none ] || die 'Restore target is not network-isolated.'
i=0
# TCP loopback is ready only after the image has stopped its temporary bootstrap
# server (that server listens on the Unix socket only).
until docker exec "$container" pg_isready -q -h 127.0.0.1 -U mybiz -d mybiz; do
    i=$((i+1))
    [ "$i" -lt 60 ] || die 'Disposable PostgreSQL did not come up.'
    sleep 1
done
docker exec -i "$container" pg_restore -w -U mybiz -d mybiz --exit-on-error --single-transaction --no-owner --no-acl < "$archive"
docker exec -i "$container" psql -X -w -U mybiz -d mybiz -v ON_ERROR_STOP=1 -At < "$script_dir/check-restored-database.sql"
