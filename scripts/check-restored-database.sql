-- A compact, non-identifying fingerprint for CI comparisons and backup rehearsals.
-- Digest ordered rows only for small critical ledgers; attachment payloads are
-- hashed individually and never printed. This is not a general-purpose DB diff.
SET TIME ZONE 'UTC';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version='21')
       OR EXISTS (SELECT 1 FROM flyway_schema_history WHERE NOT success) THEN
        RAISE EXCEPTION 'Missing or unsuccessful MyBiz database migration';
    END IF;
    IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version='22')
       AND to_regclass('price_history_by_product') IS NULL THEN
        RAISE EXCEPTION 'Missing catalog price history index';
    END IF;
    -- Check the same append-only protection as the original schema, not just
    -- the presence of the four tables. tgtype 27 is BEFORE UPDATE OR DELETE
    -- FOR EACH ROW; a conditional, disabled or differently bound trigger
    -- does not protect the annual dossier on a normal application connection.
    IF EXISTS (
        SELECT 1 FROM (VALUES
            ('annual_tax_review_revisions','annual_tax_review_history'),
            ('tax_filing_archive','tax_filing_archive_history'),
            ('tax_filing_archive_files','tax_filing_files_history'),
            ('tax_filing_archive_invalidations','tax_filing_invalidation_history')
        ) expected(relation, trigger_name)
        WHERE NOT EXISTS (
            SELECT 1 FROM pg_trigger t
            WHERE t.tgrelid=to_regclass(expected.relation)
              AND t.tgname=expected.trigger_name AND t.tgenabled='O'
              AND t.tgfoid=to_regprocedure('protect_annual_tax_review()')
              AND t.tgtype=27 AND t.tgqual IS NULL AND NOT t.tgisinternal
        )
    ) THEN
        RAISE EXCEPTION 'Missing or disabled append-only annual tax archive guard';
    END IF;
    IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version='27') AND (
       to_regprocedure('assert_complete_booked_sample_pair(uuid,uuid)') IS NULL OR NOT EXISTS (
         SELECT 1 FROM pg_trigger WHERE tgrelid=to_regclass('booked_invoice_sample_pdfs')
           AND tgname='booked_invoice_sample_pair_complete' AND tgenabled='O'
           AND tgdeferrable AND tginitdeferred
       )
    ) THEN
        RAISE EXCEPTION 'Missing or disabled booked SAMPLE pair guard';
    END IF;
    -- V21–V27 backups predate planning and remain eligible for verification.
    -- If V28 ran, the per-organization/year key must survive the restore.
    IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version='28') AND NOT EXISTS (
        SELECT 1 FROM pg_constraint c
        WHERE c.conrelid=to_regclass('annual_invoice_targets') AND c.contype='p'
          AND c.convalidated AND pg_get_constraintdef(c.oid)='PRIMARY KEY (organization_id, target_year)'
    ) THEN
        RAISE EXCEPTION 'Missing annual invoice target table or organization/year key';
    END IF;
    -- The currently supported series allocates the number and writes its invoice
    -- in the same transaction. An ahead counter skips a number, a stale one
    -- reuses one, and neither is safe to repair automatically during restore.
    IF EXISTS (
        SELECT 1 FROM official_invoice_sequences s
        FULL JOIN (
            SELECT organization_id,issue_year,max(sequence_number) AS latest
            FROM official_invoices GROUP BY organization_id,issue_year
        ) i USING (organization_id,issue_year)
        WHERE s.last_number IS DISTINCT FROM i.latest
    ) THEN
        RAISE EXCEPTION 'Restored invoice counter does not match the booked ledger';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM memberships m JOIN users u ON u.id=m.user_id WHERE m.role='OWNER' AND u.enabled) THEN
        RAISE EXCEPTION 'Expected at least one enabled MyBiz owner';
    END IF;
    IF EXISTS (SELECT 1 FROM expense_attachments WHERE encode(sha256(payload),'hex') IS DISTINCT FROM sha256)
       OR EXISTS (SELECT 1 FROM tax_filing_archive_files WHERE encode(sha256(payload),'hex') IS DISTINCT FROM sha256) THEN
        RAISE EXCEPTION 'Restored attachment bytes fail the stored checksum';
    END IF;
END;
$$;

SELECT 'flyway=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(f)::text, E'\n' ORDER BY installed_rank), ''), 'UTF8')), 'hex')
    FROM flyway_schema_history f;
SELECT 'owners=' || count(*) FROM memberships WHERE role='OWNER';
SELECT 'protected_accounts=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY user_id), ''), 'UTF8')), 'hex')
    FROM user_second_factors row_data;
SELECT 'mfa_changes=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY id), ''), 'UTF8')), 'hex')
    FROM user_mfa_audit row_data;
SELECT 'official_invoices=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,draft_id), ''), 'UTF8')), 'hex')
    FROM official_invoices row_data;
SELECT 'official_invoice_sequences=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,issue_year), ''), 'UTF8')), 'hex')
    FROM official_invoice_sequences row_data;
SELECT 'test_issuances=' || count(*) FROM test_invoice_issuances;
SELECT 'payments=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,id), ''), 'UTF8')), 'hex')
    FROM payment_receipts row_data;
SELECT 'allocations=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,payment_id,request_id,invoice_id), ''), 'UTF8')), 'hex')
    FROM payment_allocations row_data;
SELECT 'fixed_asset_movements=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,asset_id,sequence), ''), 'UTF8')), 'hex')
    FROM fixed_asset_movements row_data;
SELECT 'tax_review_revisions=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,tax_year,revision), ''), 'UTF8')), 'hex')
    FROM annual_tax_review_revisions row_data;
SELECT 'tax_filings=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,tax_year,id), ''), 'UTF8')), 'hex')
    FROM tax_filing_archive row_data;
SELECT 'tax_filing_invalidations=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n'
        ORDER BY organization_id,tax_year,filing_id), ''), 'UTF8')), 'hex')
    FROM tax_filing_archive_invalidations row_data;
SELECT 'expense_files=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(sha256, E'\n' ORDER BY organization_id,expense_id,id), ''), 'UTF8')), 'hex')
    FROM expense_attachments;
SELECT 'tax_files=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n'
        ORDER BY organization_id,tax_year,filing_id,slot), ''), 'UTF8')), 'hex')
    FROM (SELECT organization_id,tax_year,filing_id,slot,file_name,format,sha256,recorded_by,recorded_at
          FROM tax_filing_archive_files) row_data;

SELECT 'recovery_codes=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY user_id,digest), ''), 'UTF8')), 'hex')
    FROM user_mfa_recovery_codes row_data;

SELECT 'catalog_price_history=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,product_id,changed_at,id), ''), 'UTF8')), 'hex')
    FROM price_history row_data;

SELECT to_regclass('invoice_delivery_events') IS NOT NULL AS delivery_schema \gset
\if :delivery_schema
SELECT 'invoice_delivery_events=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n'
        ORDER BY organization_id,source_mode,invoice_id,revision), ''), 'UTF8')), 'hex')
    FROM invoice_delivery_events row_data;
\endif

SELECT to_regclass('document_logos') IS NOT NULL AS branding_schema \gset
\if :branding_schema
SELECT 'document_logos=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(organization_id::text || ':' || digest, E'\n'
        ORDER BY organization_id,digest), ''), 'UTF8')), 'hex')
    FROM document_logos
    WHERE digest=encode(sha256(png),'hex');
SELECT 'document_logo_references=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(id || ':' || digest, E'\n' ORDER BY id,digest), ''), 'UTF8')), 'hex')
FROM (
    SELECT 'CURRENT:' || id AS id,document_logo_digest AS digest FROM organizations
    UNION ALL SELECT 'QUOTE:' || id,party_snapshot->>'logoDigest' FROM sales_quotes
    UNION ALL SELECT 'TEST:' || draft_id,snapshot->>'logoDigest' FROM test_invoice_issuances
    UNION ALL SELECT 'OFFICIAL:' || draft_id,snapshot->>'logoDigest' FROM official_invoices
) refs WHERE digest IS NOT NULL;
\endif

SELECT 'business_partners=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,id), ''), 'UTF8')), 'hex')
    FROM business_partners row_data;
SELECT 'invoice_drafts=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,id), ''), 'UTF8')), 'hex')
    FROM invoice_drafts row_data;
SELECT 'invoice_draft_lines=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n' ORDER BY organization_id,draft_id,position), ''), 'UTF8')), 'hex')
    FROM invoice_draft_lines row_data;

SELECT to_regclass('booked_invoice_sample_pdfs') IS NOT NULL AS sample_pdf_schema \gset
\if :sample_pdf_schema
SELECT 'booked_sample_pdfs=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(organization_id::text || ':' || draft_id::text ||
        ':' || language || ':' || file_name || ':' || snapshot_hash || ':' || sha256,
        E'\n' ORDER BY organization_id,draft_id,language), ''), 'UTF8')), 'hex')
    FROM booked_invoice_sample_pdfs;
\endif

-- pg_restore can load the data before attaching the deferred triggers.
SELECT to_regprocedure('assert_complete_booked_sample_pair(uuid,uuid)') IS NOT NULL AS sample_pair_guard \gset
\if :sample_pair_guard
DO $guard$
DECLARE
    pair record;
BEGIN
    FOR pair IN SELECT DISTINCT organization_id,draft_id FROM booked_invoice_sample_pdfs LOOP
        PERFORM assert_complete_booked_sample_pair(pair.organization_id,pair.draft_id);
    END LOOP;
END;
$guard$;
\endif

SELECT to_regclass('annual_invoice_targets') IS NOT NULL AS annual_target_schema \gset
\if :annual_target_schema
SELECT 'annual_invoice_targets=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n'
        ORDER BY organization_id,target_year), ''), 'UTF8')), 'hex')
    FROM annual_invoice_targets row_data;
\endif

-- V33 added immutable live originals. pg_restore loads rows before triggers,
-- so independently check presence, the stored digest and the live/legacy boundary.
SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version='33') AS live_original_schema \gset
\if :live_original_schema
DO $originals$
BEGIN
    IF to_regclass('official_invoice_originals') IS NULL OR NOT EXISTS (
        SELECT 1 FROM pg_trigger t WHERE t.tgrelid=to_regclass('official_invoice_originals')
          AND t.tgname='official_invoice_originals_immutable' AND t.tgenabled='O'
          AND t.tgfoid=to_regprocedure('reject_invoice_compliance_mutation()')
          AND t.tgtype=27 AND t.tgqual IS NULL AND NOT t.tgisinternal
    ) OR NOT EXISTS (
        SELECT 1 FROM pg_trigger t WHERE t.tgrelid=to_regclass('official_invoices')
          AND t.tgname='official_invoice_requires_original' AND t.tgenabled='O'
          AND t.tgfoid=to_regprocedure('require_official_invoice_original()')
          AND t.tgtype=5 AND t.tgdeferrable AND t.tginitdeferred
          AND t.tgqual IS NULL AND NOT t.tgisinternal
    ) THEN
        RAISE EXCEPTION 'Missing or disabled immutable live invoice original guard';
    END IF;
    IF EXISTS (
        SELECT 1 FROM official_invoices i FULL JOIN official_invoice_originals o USING (organization_id,draft_id)
        WHERE (i.live_review_fingerprint IS NOT NULL AND o.draft_id IS NULL)
           OR (o.draft_id IS NOT NULL AND i.live_review_fingerprint IS NULL)
           OR (o.draft_id IS NOT NULL AND o.sha256 IS DISTINCT FROM encode(sha256(o.payload),'hex'))
    ) THEN
        RAISE EXCEPTION 'Missing, unexpected or corrupt live invoice original';
    END IF;
END;
$originals$;
SELECT 'official_invoice_originals=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text, E'\n'
        ORDER BY organization_id,draft_id), ''), 'UTF8')), 'hex')
    FROM (SELECT organization_id,draft_id,file_name,encode(sha256(payload),'hex') AS sha256
          FROM official_invoice_originals) row_data;
\endif

SELECT to_regclass('official_credit_notes') IS NOT NULL AS official_credit_schema \gset
\if :official_credit_schema
DO $credits$
BEGIN
    IF EXISTS (
        SELECT 1 FROM official_credit_notes c JOIN official_invoice_originals o
        ON o.organization_id=c.organization_id AND o.draft_id=c.source_id
        WHERE c.sha256 IS DISTINCT FROM encode(sha256(c.payload),'hex')
           OR c.snapshot->>'originalPdfHash' IS DISTINCT FROM o.sha256
           OR c.credit_total IS DISTINCT FROM (c.snapshot->>'total')::numeric
    ) THEN RAISE EXCEPTION 'Invalid archived official credit'; END IF;
END;
$credits$;
SELECT 'official_credit_notes=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text,E'\n' ORDER BY organization_id,credit_draft_id),''),'UTF8')),'hex')
    FROM (SELECT organization_id,credit_draft_id,source_id,issue_year,sequence_number,issued_on,source_version,
          review_fingerprint,language,credit_total,snapshot,file_name,encode(sha256(payload),'hex') AS sha256
          FROM official_credit_notes) row_data;
SELECT 'official_credit_sequences=' || count(*) || ':' ||
    encode(sha256(convert_to(coalesce(string_agg(to_jsonb(row_data)::text,E'\n' ORDER BY organization_id,issue_year),''),'UTF8')),'hex')
    FROM official_credit_sequences row_data;
\endif
