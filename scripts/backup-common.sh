# Shared private bundle format. Source this file from a wrapper that provides
# dump_to_stdout and check_archive; neither may write to the source database.

die() { printf '%s\n' "$*" >&2; exit 1; }

require_local_docker() {
    # Never stream a private dump to a remote Docker context by accident.
    if [ -n "${DOCKER_CONTEXT:-}" ]; then
        context=$DOCKER_CONTEXT
        endpoint=$(docker context inspect --format '{{(index .Endpoints "docker").Host}}' "$context") || die 'Cannot verify Docker endpoint.'
    elif [ -n "${DOCKER_HOST:-}" ]; then
        endpoint=$DOCKER_HOST
    else
        context=$(docker context show) || die 'Cannot verify Docker context.'
        endpoint=$(docker context inspect --format '{{(index .Endpoints "docker").Host}}' "$context") || die 'Cannot verify Docker endpoint.'
    fi
    case "$endpoint" in
        unix:///*) ;;
        *) die 'Use a local Docker Unix socket; remote Docker contexts are refused.' ;;
    esac
}

sha256_file() {
    # Take the digest only. The filename is deliberately not stored or executed.
    if command -v sha256sum >/dev/null 2>&1; then
        output=$(sha256sum < "$1") || return 1
    elif command -v shasum >/dev/null 2>&1; then
        output=$(shasum -a 256 < "$1") || return 1
    else
        return 1
    fi
    printf '%s\n' "${output%% *}"
}

publish_bundle() (
    set -eu
    umask 077
    root=$1
    [ -d "$root" ] || mkdir -p -- "$root"
    root=$(cd -- "$root" && pwd -P)
    release=${MYBIZ_BACKUP_RELEASE:-unknown}
    case "$release" in
        ''|*[!A-Za-z0-9._-]*) die 'Invalid MYBIZ_BACKUP_RELEASE.' ;;
    esac
    [ "${#release}" -le 80 ] || die 'Release label is too long.'
    temp=$(mktemp -d "$root/.mybiz-backup.XXXXXXXX")
    cleanup_bundle() {
        rm -f -- "$temp/mybiz.dump" "$temp/mybiz.dump.sha256" "$temp/metadata.txt"
        rmdir -- "$temp" 2>/dev/null || true
    }
    trap cleanup_bundle EXIT
    trap 'exit 1' HUP INT TERM
    stamp=$(date -u '+%Y%m%dT%H%M%SZ')
    tail=${temp##*.}
    final="$root/mybiz-$stamp-$tail"
    [ ! -e "$final" ] && [ ! -L "$final" ] || die 'Backup destination already exists.'
    dump_to_stdout > "$temp/mybiz.dump" || die 'pg_dump failed; no backup was published.'
    [ -s "$temp/mybiz.dump" ] || die 'pg_dump produced an empty archive.'
    check_archive < "$temp/mybiz.dump" || die 'The archive could not be read; no backup was published.'
    digest=$(sha256_file "$temp/mybiz.dump") || die 'SHA-256 tool required.'
    printf '%s\n' "$digest" > "$temp/mybiz.dump.sha256"
    printf 'format=mybiz-postgres-custom-v1\npostgres_major=17\ncreated_utc=%s\nrelease=%s\n' "$stamp" "$release" > "$temp/metadata.txt"
    # The hidden temporary directory and target share a parent/filesystem.
    mv -- "$temp" "$final"
    trap - EXIT HUP INT TERM
    printf '%s\n' "$final"
)

verify_bundle() {
    bundle=$1
    for name in mybiz.dump mybiz.dump.sha256 metadata.txt; do
        [ -f "$bundle/$name" ] && [ ! -L "$bundle/$name" ] || die 'Invalid backup bundle.'
    done
    [ "$(wc -c < "$bundle/mybiz.dump.sha256")" -eq 65 ] || die 'Invalid SHA-256 file.'
    [ "$(wc -c < "$bundle/metadata.txt")" -le 300 ] || die 'Invalid backup metadata.'
    expected=$(cat "$bundle/mybiz.dump.sha256")
    case "$expected" in ''|*[!0-9a-f]*) die 'Invalid SHA-256 value.' ;; esac
    [ "${#expected}" -eq 64 ] || die 'Invalid SHA-256 value.'
    grep -Fxq 'format=mybiz-postgres-custom-v1' "$bundle/metadata.txt" || die 'Unsupported bundle format.'
    grep -Fxq 'postgres_major=17' "$bundle/metadata.txt" || die 'PostgreSQL 17 bundle required.'
    actual=$(sha256_file "$bundle/mybiz.dump") || die 'SHA-256 tool required.'
    [ "$actual" = "$expected" ] || die 'Backup SHA-256 mismatch; restore refused.'
}

# Resolve and validate the same source for both backup formats.
configure_backup_source() {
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
}
dump_to_stdout() { docker exec -i "$resolved" pg_dump -w -U mybiz -d mybiz --format=custom --no-owner --no-acl; }
check_archive() { docker exec -i "$resolved" pg_restore --list >/dev/null; }
