#!/bin/sh
# Package the exact image IDs built and tested in a trusted, disposable local runner.
set -eu
umask 077
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
[ "$#" -eq 5 ] || { echo 'Usage: package-portainer.sh COMMIT OUTPUT DB_IMAGE_ID BACKEND_IMAGE_ID FRONTEND_IMAGE_ID' >&2; exit 1; }
rev=$1
out=$2
case "$rev" in *[!0-9a-f]*|'') exit 1 ;; esac
[ "${#rev}" -eq 40 ] || exit 1
. "$root/scripts/backup-common.sh"
require_local_docker
for image in "$3" "$4" "$5"; do
    case "$image" in sha256:*) hex=${image#sha256:} ;; *) die 'Use exact Docker image IDs.' ;; esac
    case "$hex" in *[!0-9a-f]*|'') die 'Malformed Docker image ID.' ;; esac
    [ "${#hex}" -eq 64 ] || die 'Malformed Docker image ID.'
    [ "$(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$image")" = linux/amd64 ]         || die 'This package is only for the Linux amd64 Synology target.'
done
scope=${MYBIZ_PACKAGE_SCOPE:-isolated-ci}
case "$scope" in isolated-ci|synthetic-private-nas) ;; *) die 'Invalid package scope.' ;; esac
mkdir -- "$out"
printf 'source_commit=%s\nplatform=linux/amd64\nproduction_release=not_authorized\ndeployment_scope=%s\n' "$rev" "$scope" > "$out/BUILD.info"

tag_image() {
    tag=mybiz-nas-$1:$rev
    expected=$2
    # Packaging must never replace a different release image at the same local tag.
    found=$(docker image inspect --format '{{.Id}}' "$tag" 2>/dev/null || true)
    [ -z "$found" ] || [ "$found" = "$expected" ] || die "Local tag conflicts with $tag."
    docker image tag "$expected" "$tag"
    printf '%s %s\n' "$expected" "$tag" >> "$out/IMAGE_IDS"
}
tag_image db "$3"
tag_image backend "$4"
tag_image frontend "$5"
sed "s/@RELEASE_COMMIT@/$rev/g" "$root/deploy/portainer.compose.yml.in" > "$out/portainer.compose.yml"
cp "$root/docs/PORTAINER_PACKAGE.md" "$root/docs/BACKUP_RESTORE.md" "$out/"
mkdir "$out/scripts"
for name in backup-common.sh backup-database.sh check-restored-database.sql verify-restore.sh verify-portainer-images.sh; do
    cp "$root/scripts/$name" "$out/scripts/"
done
# Do not hide a failure in docker save behind a successful gzip exit.
docker image save -o "$out/images.tar" "mybiz-nas-db:$rev" "mybiz-nas-backend:$rev" "mybiz-nas-frontend:$rev"
gzip -n "$out/images.tar"
(cd "$out" && sha256sum BUILD.info IMAGE_IDS portainer.compose.yml PORTAINER_PACKAGE.md BACKUP_RESTORE.md images.tar.gz scripts/* > SHA256SUMS)
