#!/bin/sh
# Read-only verification after loading the already-verified image archive.
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
. "$base/scripts/backup-common.sh"
require_local_docker
cd "$base"
sha256sum -c SHA256SUMS >/dev/null
commit=$(sed -n 's/^source_commit=//p' BUILD.info)
case "$commit" in *[!0-9a-f]*|'') die 'Invalid build commit.' ;; esac
[ "${#commit}" -eq 40 ] || die 'Invalid build commit.'
[ "$(wc -l < IMAGE_IDS | tr -d '[:space:]')" = 3 ] || die 'Expected exactly three images.'
for component in db backend frontend; do
    ref="mybiz-nas-$component:$commit"
    expected=$(awk -v ref="$ref" '$2==ref {print $1}' IMAGE_IDS)
    case "$expected" in sha256:*) tail=${expected#sha256:} ;; *) die "Missing image ID for $ref." ;; esac
    case "$tail" in *[!a-f0-9]*|'') die "Invalid image ID for $ref." ;; esac
    [ "${#tail}" -eq 64 ] || die "Invalid image ID for $ref."
    actual=$(docker image inspect --format '{{.Id}} {{.Os}}/{{.Architecture}}' "$ref")
    [ "$actual" = "$expected linux/amd64" ] || die "Wrong image or architecture at $ref."
done
printf 'MyBiz amd64 images verified for %s\n' "$commit"
