#!/bin/sh
# Creates and drops two named scratch databases within the CI's disposable db container.
set -eu
[ "${GITHUB_ACTIONS:-}" = true ] || { echo 'Run only on the disposable GitHub runner.' >&2; exit 1; }
[ "$#" -eq 1 ] || exit 1
script=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
tmp=$(mktemp -d)
original=mybiz_pdf_rehearsal
restored=mybiz_pdf_restored
made_original=
made_restore=
pg() { docker compose exec -T db "$@"; }
cleanup() {
    [ -z "$made_original" ] || pg dropdb -U mybiz --if-exists --force "$original" >/dev/null 2>&1 || true
    [ -z "$made_restore" ] || pg dropdb -U mybiz --if-exists --force "$restored" >/dev/null 2>&1 || true
    rm -rf -- "$tmp"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
python3 "$script/seed-booked-pdf-restore.py" "$1" > "$tmp/fixture.sql"
pg createdb -U mybiz "$original"
made_original=yes
pg createdb -U mybiz "$restored"
made_restore=yes
pg pg_dump -U mybiz --schema-only --no-owner --no-acl mybiz > "$tmp/schema.sql"
pg pg_dump -U mybiz --data-only --table=public.flyway_schema_history --no-owner --no-acl mybiz > "$tmp/flyway.sql"
pg psql -X -qw -U mybiz -d "$original" -v ON_ERROR_STOP=1 < "$tmp/schema.sql"
pg psql -X -qw -U mybiz -d "$original" -v ON_ERROR_STOP=1 < "$tmp/flyway.sql"
pg psql -X -qw -U mybiz -d "$original" -v ON_ERROR_STOP=1 < "$tmp/fixture.sql"
pg pg_dump -U mybiz --format=custom --no-owner --no-acl "$original" > "$tmp/fixture.dump"
pg pg_restore -w -U mybiz -d "$restored" --exit-on-error --single-transaction --no-owner --no-acl < "$tmp/fixture.dump"
for database in "$original" "$restored"; do
    pg psql -X -qw -At -U mybiz -d "$database" -v ON_ERROR_STOP=1 < "$script/check-restored-database.sql" > "$tmp/$database.report"
    pg psql -X -qw -At -U mybiz -d "$database" -v ON_ERROR_STOP=1 -c \
        "SELECT language,sha256,replace(encode(payload,'base64'),E'\n','') FROM booked_invoice_sample_pdfs ORDER BY language" > "$tmp/$database.bytes"
done
grep -Eq '^booked_sample_pdfs=2:' "$tmp/$original.report"
diff -q "$tmp/$original.report" "$tmp/$restored.report"
diff -q "$tmp/$original.bytes" "$tmp/$restored.bytes"
# The restore check must detect a missing guard and already-loaded inconsistent data.
# Each corruption is inside a transaction on the disposable restore target, never committed.
reject_restore_check() {
    if { printf 'BEGIN;\n%s\n' "$1"; cat "$script/check-restored-database.sql"; printf 'ROLLBACK;\n'; } |
        pg psql -X -qw -At -U mybiz -d "$restored" -v ON_ERROR_STOP=1 > "$tmp/rejected.log" 2>&1; then
        echo 'A damaged sample archive passed restore verification.' >&2
        exit 1
    fi
    grep -F "$2" "$tmp/rejected.log"
}
reject_restore_check 'ALTER TABLE booked_invoice_sample_pdfs DISABLE TRIGGER booked_invoice_sample_pair_complete;' \
    'Missing or disabled booked SAMPLE pair guard'
reject_restore_check "ALTER TABLE booked_invoice_sample_pdfs DISABLE TRIGGER booked_invoice_sample_pdfs_immutable;
    DELETE FROM booked_invoice_sample_pdfs WHERE language='en';
    ALTER TABLE booked_invoice_sample_pdfs ENABLE TRIGGER booked_invoice_sample_pdfs_immutable;" \
    'Booked SAMPLE archive must contain both correctly linked languages'
reject_restore_check 'UPDATE official_invoice_sequences SET last_number=last_number+1;' \
    'Restored invoice counter does not match the booked ledger'
reject_restore_check 'INSERT INTO official_invoice_sequences(organization_id,issue_year,last_number)
        SELECT organization_id,issue_year-1,1 FROM official_invoice_sequences;' \
    'Restored invoice counter does not match the booked ledger'
pg psql -X -qw -At -U mybiz -d "$restored" -v ON_ERROR_STOP=1 < "$script/test-restored-invoice-sequence.sql"
pg psql -X -qw -At -U mybiz -d "$restored" -v ON_ERROR_STOP=1 < "$script/check-restored-database.sql" > "$tmp/post-rehearsal.report"
diff -q "$tmp/$original.report" "$tmp/post-rehearsal.report"
pg psql -XqAt -U mybiz -d mybiz -v ON_ERROR_STOP=1 -c \
    "select not exists(select 1 from booked_invoice_sample_pdfs) and not exists(select 1 from official_invoices)" | grep -Fx t
echo 'Both original synthetic PDF byte arrays and SHA-256 values survived the isolated restore.'
