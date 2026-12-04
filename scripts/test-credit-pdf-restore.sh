#!/bin/sh
# For disposable PostgreSQL only. The prefix executes PostgreSQL client tools
# against either the CI db container or an isolated native test cluster.
set -eu
[ "${MYBIZ_DISPOSABLE_CREDIT_RESTORE:-}" = 1 ] && [ "$#" -gt 0 ] || {
    echo 'A disposable credit fixture and explicit client prefix are required.' >&2
    exit 1
}
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
source_db=mybiz_credit_rehearsal
restore_db=mybiz_credit_restored
umask 077
tmp=$(mktemp -d)
made_restore=
cleanup() {
    if [ "$made_restore" = yes ]; then
        "$@" dropdb --no-password -U mybiz --if-exists --force "$restore_db" >/dev/null 2>&1 ||
            echo 'Failed to remove disposable restore database.' >&2
    fi
    rm -rf -- "$tmp"
}
trap 'cleanup "$@"' EXIT
trap 'exit 1' HUP INT TERM

# Verify and capture the source before writing a dump; never dump an app database.
"$@" psql -X -qw -At -U mybiz -d "$source_db" -v ON_ERROR_STOP=1 \
    < "$here/check-credit-pdf-restore.sql" > "$tmp/original.bytes"
"$@" pg_dump --no-password -U mybiz --format=custom --schema=credit_rehearsal \
    --no-owner --no-acl "$source_db" > "$tmp/sample-credit.dump"
# No drop, overwrite or restore in-place. A name collision fails.
"$@" createdb --no-password -U mybiz --template=template0 "$restore_db"
made_restore=yes
"$@" pg_restore --no-password -U mybiz -d "$restore_db" --exit-on-error \
    --single-transaction --no-owner --no-acl < "$tmp/sample-credit.dump"
"$@" psql -X -qw -At -U mybiz -d "$restore_db" -v ON_ERROR_STOP=1 \
    < "$here/check-credit-pdf-restore.sql" > "$tmp/restored.bytes"

if ! cmp -s "$tmp/original.bytes" "$tmp/restored.bytes"; then
    echo 'Restored synthetic credit links, snapshots or PDF bytes differ.' >&2
    exit 1
fi
# A changed source-line quantity with otherwise intact PDF bytes and digests
# must be rejected. ON_ERROR_STOP closes and rolls back only this scratch probe.
if { printf '%s\n' 'BEGIN; UPDATE credit_rehearsal.invoice_lines l SET quantity=l.quantity+0.01 FROM credit_rehearsal.sample_originals o WHERE (l.org,l.source)=(o.org,o.source);';
     cat "$here/check-credit-pdf-restore.sql"; printf '%s\n' 'ROLLBACK;'; } |
    "$@" psql -X -qw -At -U mybiz -d "$restore_db" -v ON_ERROR_STOP=1 > "$tmp/mismatch.log" 2>&1; then
    echo 'Restore verification accepted changed original quantities.' >&2
    exit 1
fi
grep -Fq 'Restored original line disagrees with its archived snapshot' "$tmp/mismatch.log"
"$@" dropdb --no-password -U mybiz --force "$restore_db"
made_restore=
echo 'Restored both synthetic credit pairs and original PDFs byte-for-byte; links, exact balances and immutability held.'
