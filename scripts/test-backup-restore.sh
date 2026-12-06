#!/bin/sh
# Use against the disposable Compose test instance after the authenticated smoke suite.
set -eu
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
[ "$#" -eq 1 ] || { printf '%s\n' 'Provide the disposable Compose database container ID.' >&2; exit 1; }
source=$1
case "$source" in ''|-*|*[!0-9a-f]*) exit 1 ;; esac
scratch=$(mktemp -d)
cleanup_test() { rm -rf -- "$scratch"; }
trap cleanup_test EXIT
trap 'exit 1' HUP INT TERM
docker exec -i "$source" psql -X -q -w -U mybiz -d mybiz -v ON_ERROR_STOP=1 -At \
    < "$script_dir/check-restored-database.sql" > "$scratch/source.txt"
bundle=$(sh "$script_dir/backup-database.sh" "$source" "$scratch/bundles")
db_image=$(docker inspect --format '{{.Image}}' "$source")
sh "$script_dir/verify-restore.sh" "$bundle" --image "$db_image" > "$scratch/restored.txt"
# The critical fixtures must actually exist, not merely agree on an empty set.
grep -Eq '^expense_files=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^tax_files=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^tax_review_revisions=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^tax_filings=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^tax_filing_invalidations=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^payments=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^fixed_asset_movements=[1-9][0-9]*:' "$scratch/source.txt"
# The smoke fixtures leave a cleared year and a different year with explicit zero.
grep -Eq '^annual_invoice_targets=[1-9][0-9]*:' "$scratch/source.txt"
grep -Eq '^test_issuances=[1-9][0-9]*$' "$scratch/source.txt"
# The validator includes a DO command tag in normal psql; normalize output only
# by selecting the expected non-identifying key/value lines.
grep -E '^[a-z_]+=' "$scratch/restored.txt" > "$scratch/summary.txt"
diff -u "$scratch/source.txt" "$scratch/summary.txt"

mkdir "$scratch/damaged"
cp "$bundle/metadata.txt" "$bundle/mybiz.dump.sha256" "$bundle/mybiz.dump" "$scratch/damaged/"
printf 'damaged\n' >> "$scratch/damaged/mybiz.dump"
if sh "$script_dir/verify-restore.sh" "$scratch/damaged" > "$scratch/damage.out" 2>&1; then
    printf '%s\n' 'Corrupted backup was accepted.' >&2; exit 1
fi
grep -Fq 'Backup SHA-256 mismatch; restore refused.' "$scratch/damage.out"
if DOCKER_CONTEXT= DOCKER_HOST=ssh://not-a-real-endpoint.invalid sh "$script_dir/verify-restore.sh" "$bundle" > "$scratch/remote.out" 2>&1; then
    printf '%s\n' 'Remote Docker context unexpectedly accepted.' >&2; exit 1
fi
grep -Fq 'remote Docker contexts are refused.' "$scratch/remote.out"
printf '%s\n' 'Backup/restore passed: populated ledgers, exact attachment digests, schema and ownership, and corrupt archive rejection.'
