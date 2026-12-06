#!/bin/sh
# Rehearsal only. No options or environment variables can select a target database.
set -eu
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
usage='Usage: sh scripts/verify-restore.sh TRUSTED_BACKUP_DIRECTORY [--image PINNED_MYBIZ_DB_IMAGE_OR_LOCAL_ID]'
image=postgres:17-alpine
case "$#" in
    1) ;;
    3)
        [ "$2" = --image ] || die "$usage"
        image=$3
        case "$image" in ''|*[!a-z0-9/:@._-]*) die 'A pinned MyBiz database image or exact local image ID is required.' ;; esac
        printf '%s\n' "$image" | grep -Eq '^(sha256:[a-f0-9]{64}|ghcr\.io/kovacdamjan/mybiz-([a-z0-9]+-)*db@sha256:[a-f0-9]{64})$' \
            || die 'A pinned MyBiz database image or exact local image ID is required.'
        ;;
    *) die "$usage" ;;
esac
# Verify before doing anything with Docker. Use only a trusted MyBiz dump.
verify_bundle "$1"
require_local_docker
archive="$1/mybiz.dump"

# Resolve once on the verified local host, then start by the immutable image
# ID. A changed tag or unavailable image must never trigger a registry pull.
image_id=$(docker image inspect --format '{{.Id}}' "$image") \
    || die 'The chosen PostgreSQL image must already be present locally.'
case "$image_id" in ''|*[!a-f0-9:hs]*) die 'Docker did not return an exact image ID.' ;; esac
printf '%s\n' "$image_id" | grep -Eq '^sha256:[a-f0-9]{64}$' || die 'Docker did not return an exact image ID.'
[ "$#" -ne 3 ] || [ "${image#sha256:}" = "$image" ] || [ "$image_id" = "$image" ] \
    || die 'Docker returned a different image ID.'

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
    -e POSTGRES_DB=mybiz -e POSTGRES_USER=mybiz -e POSTGRES_HOST_AUTH_METHOD=trust "$image_id") \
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
version=$(docker exec "$container" psql -X -qw -U mybiz -d mybiz -Atc 'SHOW server_version_num') \
    || die 'Could not verify the restore PostgreSQL version.'
case "$version" in 17[0-9][0-9][0-9][0-9]) ;; *) die 'The restore target must be PostgreSQL 17.' ;; esac
docker exec -i "$container" pg_restore -w -U mybiz -d mybiz --exit-on-error --single-transaction --no-owner --no-acl < "$archive"
docker exec -i "$container" psql -X -w -U mybiz -d mybiz -v ON_ERROR_STOP=1 -At < "$script_dir/check-restored-database.sql"
