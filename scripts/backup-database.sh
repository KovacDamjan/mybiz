#!/bin/sh
# Usage: sh scripts/backup-database.sh DB_CONTAINER BACKUP_DIRECTORY
set -eu
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
[ "$#" -eq 2 ] || die 'Usage: sh scripts/backup-database.sh DB_CONTAINER BACKUP_DIRECTORY'
require_local_docker
configure_backup_source "$1"
publish_bundle "$2"
