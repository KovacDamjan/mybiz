-- Only isolated test records may leave the working tables. The numbered live ledger is
-- never changed, sequence counters are never reset, and shares with quotes/contracts stay.
CREATE TABLE test_invoice_maintenance_backups (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload)='object'),
    cleaned_at timestamptz,
    restored_at timestamptz,
    CHECK (restored_at IS NULL OR (cleaned_at IS NOT NULL AND restored_at>=cleaned_at))
);
CREATE INDEX test_invoice_maintenance_by_org ON test_invoice_maintenance_backups(organization_id,created_at DESC);

CREATE FUNCTION test_invoice_maintenance_bundle(org uuid) RETURNS jsonb
LANGUAGE sql STABLE AS $$
WITH eligible AS MATERIALIZED (
    SELECT i.* FROM test_invoice_issuances i WHERE i.organization_id=org
      AND i.snapshot->>'mode'='TEST'
      AND NOT EXISTS(SELECT 1 FROM official_invoices o WHERE o.organization_id=org AND o.draft_id=i.draft_id)
      AND NOT EXISTS(SELECT 1 FROM sales_quotes q WHERE q.organization_id=org AND q.converted_draft_id=i.draft_id)
      AND NOT EXISTS(SELECT 1 FROM recurring_invoice_runs r WHERE r.organization_id=org AND r.draft_id=i.draft_id)
), alloc AS MATERIALIZED (
    SELECT a.* FROM payment_allocations a WHERE a.organization_id=org AND a.source_mode='TEST'
      AND a.test_source_id IN (SELECT draft_id FROM eligible)
), receipts AS MATERIALIZED (
    SELECT p.* FROM payment_receipts p WHERE p.organization_id=org AND p.source_mode='TEST'
      AND p.id IN (SELECT payment_id FROM alloc)
      AND NOT EXISTS(
        SELECT 1 FROM payment_allocations remaining
        WHERE remaining.organization_id=org AND remaining.payment_id=p.id
          AND (remaining.source_mode<>'TEST' OR remaining.test_source_id NOT IN (SELECT draft_id FROM eligible)))
), credits AS MATERIALIZED (
    SELECT c.* FROM credit_note_drafts c WHERE c.organization_id=org
      AND c.official_source_id IS NULL AND c.test_source_id IN (SELECT draft_id FROM eligible)
)
SELECT jsonb_build_object(
 'version',1,'organizationId',org,
 'invoices',coalesce((SELECT jsonb_agg(to_jsonb(i)-'test_number' ORDER BY i.draft_id) FROM eligible i),'[]'),
 'drafts',coalesce((SELECT jsonb_agg(to_jsonb(d) ORDER BY d.id) FROM invoice_drafts d
     WHERE d.organization_id=org AND d.id IN (SELECT draft_id FROM eligible)),'[]'),
 'draftLines',coalesce((SELECT jsonb_agg(to_jsonb(l) ORDER BY l.draft_id,l.position) FROM invoice_draft_lines l
     WHERE l.organization_id=org AND l.draft_id IN (SELECT draft_id FROM eligible)),'[]'),
 'delivery',coalesce((SELECT jsonb_agg(to_jsonb(e) ORDER BY e.invoice_id,e.revision) FROM invoice_delivery_events e
     WHERE e.organization_id=org AND e.source_mode='TEST' AND e.test_invoice_id IN (SELECT draft_id FROM eligible)),'[]'),
 'payments',coalesce((SELECT jsonb_agg(to_jsonb(p) ORDER BY p.id) FROM receipts p),'[]'),
 'allocations',coalesce((SELECT jsonb_agg(to_jsonb(a) ORDER BY a.payment_id,a.request_id,a.invoice_id) FROM alloc a),'[]'),
 'creditDrafts',coalesce((SELECT jsonb_agg(to_jsonb(c) ORDER BY c.id) FROM credits c),'[]'),
 'creditLines',coalesce((SELECT jsonb_agg(to_jsonb(l) ORDER BY l.credit_draft_id,l.source_position) FROM credit_note_draft_lines l
     WHERE l.organization_id=org AND l.credit_draft_id IN (SELECT id FROM credits)),'[]'),
 'protectedInvoices',(SELECT count(*) FROM test_invoice_issuances i WHERE i.organization_id=org)-(SELECT count(*) FROM eligible)
);
$$;

CREATE FUNCTION clean_test_invoice_maintenance_backup(org uuid, backup_id uuid) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    saved test_invoice_maintenance_backups%ROWTYPE;
    ids uuid[];
    count_deleted integer;
BEGIN
    PERFORM set_config('lock_timeout','3s',true);
    SELECT b.* INTO saved FROM test_invoice_maintenance_backups b WHERE b.organization_id=org AND b.id=backup_id FOR UPDATE;
    IF NOT FOUND OR saved.cleaned_at IS NOT NULL THEN
        RAISE EXCEPTION 'Maintenance backup missing or already used' USING ERRCODE='23514';
    END IF;
    -- The operation either completes with all constraints enabled again, or rolls back
    -- including any temporary trigger changes. Unrelated sessions cannot write here.
    LOCK TABLE credit_note_draft_lines,credit_note_drafts,invoice_delivery_events,invoice_draft_lines,invoice_drafts,
        official_invoices,payment_allocations,payment_receipts,recurring_invoice_runs,sales_quotes,test_invoice_issuances
        IN SHARE ROW EXCLUSIVE MODE;
    IF test_invoice_maintenance_bundle(org) IS DISTINCT FROM saved.payload THEN
        RAISE EXCEPTION 'Test records changed after backup' USING ERRCODE='23514';
    END IF;
    ids:=ARRAY(SELECT (v->>'draft_id')::uuid FROM jsonb_array_elements(saved.payload->'invoices') v);
    IF cardinality(ids)=0 THEN
        RAISE EXCEPTION 'No eligible test records' USING ERRCODE='23514';
    END IF;
    IF EXISTS(SELECT 1 FROM official_invoices o WHERE o.organization_id=org AND o.draft_id=ANY(ids)) THEN
        RAISE EXCEPTION 'Live invoice excluded from maintenance' USING ERRCODE='23514';
    END IF;
    DELETE FROM credit_note_drafts c WHERE c.organization_id=org AND c.official_source_id IS NULL AND c.test_source_id=ANY(ids);
    ALTER TABLE invoice_delivery_events DISABLE TRIGGER invoice_delivery_history;
    DELETE FROM invoice_delivery_events e WHERE e.organization_id=org AND e.source_mode='TEST' AND e.test_invoice_id=ANY(ids);
    ALTER TABLE invoice_delivery_events ENABLE TRIGGER invoice_delivery_history;
    ALTER TABLE payment_allocations DISABLE TRIGGER payment_allocations_history;
    DELETE FROM payment_allocations a WHERE a.organization_id=org AND a.source_mode='TEST' AND a.test_source_id=ANY(ids);
    ALTER TABLE payment_allocations ENABLE TRIGGER payment_allocations_history;
    ALTER TABLE payment_receipts DISABLE TRIGGER payment_receipts_history;
    DELETE FROM payment_receipts p WHERE p.organization_id=org AND p.source_mode='TEST'
      AND p.id IN (SELECT (v->>'id')::uuid FROM jsonb_array_elements(saved.payload->'payments') v);
    ALTER TABLE payment_receipts ENABLE TRIGGER payment_receipts_history;
    ALTER TABLE test_invoice_issuances DISABLE TRIGGER test_invoice_immutable;
    DELETE FROM test_invoice_issuances i WHERE i.organization_id=org AND i.draft_id=ANY(ids) AND i.snapshot->>'mode'='TEST';
    GET DIAGNOSTICS count_deleted = ROW_COUNT;
    ALTER TABLE test_invoice_issuances ENABLE TRIGGER test_invoice_immutable;
    IF count_deleted<>cardinality(ids) THEN
        RAISE EXCEPTION 'Test invoice count changed' USING ERRCODE='23514';
    END IF;
    DELETE FROM invoice_drafts d WHERE d.organization_id=org AND d.id=ANY(ids);
    UPDATE test_invoice_maintenance_backups b SET cleaned_at=clock_timestamp()
      WHERE b.organization_id=org AND b.id=backup_id;
    RETURN count_deleted;
END;
$$;

CREATE FUNCTION restore_test_invoice_maintenance_backup(org uuid, backup_id uuid) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    saved test_invoice_maintenance_backups%ROWTYPE;
BEGIN
    PERFORM set_config('lock_timeout','3s',true);
    SELECT b.* INTO saved FROM test_invoice_maintenance_backups b WHERE b.organization_id=org AND b.id=backup_id FOR UPDATE;
    IF NOT FOUND OR saved.cleaned_at IS NULL OR saved.restored_at IS NOT NULL THEN
        RAISE EXCEPTION 'Maintenance backup cannot be restored' USING ERRCODE='23514';
    END IF;
    -- Only this application's own retained backup is accepted. Standard keys and
    -- constraints protect against collision with a subsequently added record.
    INSERT INTO invoice_drafts SELECT r.* FROM jsonb_populate_recordset(NULL::invoice_drafts,saved.payload->'drafts') r WHERE r.organization_id=org;
    INSERT INTO invoice_draft_lines SELECT r.* FROM jsonb_populate_recordset(NULL::invoice_draft_lines,saved.payload->'draftLines') r WHERE r.organization_id=org;
    INSERT INTO test_invoice_issuances(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_at,issued_by,source_version,snapshot)
      SELECT r.organization_id,r.draft_id,r.issue_year,r.sequence_number,r.issued_on,r.issued_at,r.issued_by,r.source_version,r.snapshot
      FROM jsonb_populate_recordset(NULL::test_invoice_issuances,saved.payload->'invoices') r
      WHERE r.organization_id=org AND r.snapshot->>'mode'='TEST';
    INSERT INTO credit_note_drafts SELECT r.* FROM jsonb_populate_recordset(NULL::credit_note_drafts,saved.payload->'creditDrafts') r
      WHERE r.organization_id=org AND r.official_source_id IS NULL;
    INSERT INTO credit_note_draft_lines SELECT r.* FROM jsonb_populate_recordset(NULL::credit_note_draft_lines,saved.payload->'creditLines') r WHERE r.organization_id=org;
    INSERT INTO payment_receipts SELECT r.* FROM jsonb_populate_recordset(NULL::payment_receipts,saved.payload->'payments') r
      WHERE r.organization_id=org AND r.source_mode='TEST';
    INSERT INTO payment_allocations SELECT r.* FROM jsonb_populate_recordset(NULL::payment_allocations,saved.payload->'allocations') r
      WHERE r.organization_id=org AND r.source_mode='TEST';
    INSERT INTO invoice_delivery_events SELECT r.* FROM jsonb_populate_recordset(NULL::invoice_delivery_events,saved.payload->'delivery') r
      WHERE r.organization_id=org AND r.source_mode='TEST';
    UPDATE test_invoice_maintenance_backups b SET restored_at=clock_timestamp()
      WHERE b.organization_id=org AND b.id=backup_id;
    RETURN jsonb_array_length(saved.payload->'invoices');
END;
$$;

REVOKE EXECUTE ON FUNCTION test_invoice_maintenance_bundle(uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION clean_test_invoice_maintenance_backup(uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION restore_test_invoice_maintenance_backup(uuid,uuid) FROM PUBLIC;
