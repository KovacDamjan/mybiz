#!/bin/sh
# Usage: sh scripts/backup-database.sh DB_CONTAINER BACKUP_DIRECTORY
set -eu
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
[ "$#" -eq 2 ] || die 'Usage: sh scripts/backup-database.sh DB_CONTAINER BACKUP_DIRECTORY'
require_local_docker
source_container=$1
case "$source_container" in ''|-*|*[!A-Za-z0-9_.-]*) die 'Invalid database container name/ID.' ;; esac
# Resolve once to an immutable container ID. Inspect only the needed fields
# rather than printing environment variables from the database container.
resolved=$(docker inspect --type container --format '{{.Id}}' "$source_container") || die 'Cannot find the source database container.'
service=$(docker inspect --type container --format '{{index .Config.Labels "com.docker.compose.service"}}' "$resolved")
[ "$service" = db ] || die 'Source is not a Compose db service.'
valid=$(docker exec -i "$resolved" psql -X -w -U mybiz -d mybiz -v ON_ERROR_STOP=1 -Atc \
  "SELECT current_setting('server_version_num')::int/10000=17 AND to_regclass('public.flyway_schema_history') IS NOT NULL AND to_regclass('public.tax_filing_archive_files') IS NOT NULL;")
[ "$valid" = t ] || die 'Expected a migrated MyBiz PostgreSQL 17 source.'
dump_to_stdout() { docker exec -i "$resolved" pg_dump -w -U mybiz -d mybiz --format=custom --no-owner --no-acl; }
check_archive() { docker exec -i "$resolved" pg_restore --list >/dev/null; }
publish_bundle "$2"
