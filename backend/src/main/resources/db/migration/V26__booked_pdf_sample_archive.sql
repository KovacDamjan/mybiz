-- Deliberately a sample archive, distinct from any future legal originals.
-- No HTTP access and no link into accounting, delivery or official filing.
CREATE TABLE booked_invoice_sample_pdfs (
    organization_id uuid NOT NULL,
    draft_id uuid NOT NULL,
    language text NOT NULL CHECK (language IN ('sl','en')),
    file_name text NOT NULL,
    snapshot_hash text NOT NULL CHECK (snapshot_hash ~ '^[0-9a-f]{64}$'),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 32 AND 8388608
        AND substring(payload FOR 5)=convert_to('%PDF-','UTF8')),
    sha256 text GENERATED ALWAYS AS (encode(sha256(payload),'hex')) STORED,
    captured_by uuid NOT NULL REFERENCES users(id),
    captured_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,draft_id,language),
    FOREIGN KEY (organization_id,draft_id) REFERENCES official_invoices(organization_id,draft_id),
    CHECK (file_name ~ '^SAMPLE-[0-9]{4}-[0-9]+-(sl|en)[.]pdf$')
);
CREATE TRIGGER booked_invoice_sample_pdfs_immutable
  BEFORE UPDATE OR DELETE ON booked_invoice_sample_pdfs
  FOR EACH ROW EXECUTE FUNCTION reject_invoice_compliance_mutation();
CREATE TRIGGER booked_invoice_sample_pdfs_no_truncate
  BEFORE TRUNCATE ON booked_invoice_sample_pdfs
  FOR EACH STATEMENT EXECUTE FUNCTION reject_invoice_compliance_mutation();

CREATE FUNCTION store_booked_sample_pdf(p_org uuid,p_draft uuid,p_actor uuid,p_language text,
    p_file_name text,p_snapshot_hash text,p_payload bytea)
RETURNS text LANGUAGE plpgsql SET search_path=public,pg_catalog AS $$
DECLARE
    expected_name text;
    expected_hash text;
    persisted booked_invoice_sample_pdfs%ROWTYPE;
BEGIN
    IF p_language IS NULL OR p_language NOT IN ('sl','en') THEN
        RAISE EXCEPTION 'Unsupported sample language' USING ERRCODE='22023';
    END IF;
    PERFORM 1 FROM users u JOIN memberships m ON m.user_id=u.id
        WHERE u.id=p_actor AND u.enabled AND m.organization_id=p_org AND m.role='OWNER' FOR SHARE OF u,m;
    IF NOT FOUND THEN RAISE EXCEPTION 'Owner required' USING ERRCODE='42501'; END IF;

    SELECT 'SAMPLE-'||i.issue_year||'-'||i.sequence_number||'-'||p_language||'.pdf',
        encode(sha256(convert_to(i.snapshot::text,'UTF8')),'hex')
    INTO expected_name,expected_hash
    FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft;
    IF NOT FOUND THEN RAISE EXCEPTION 'Booked invoice unavailable' USING ERRCODE='P0002'; END IF;
    IF p_file_name IS DISTINCT FROM expected_name OR p_snapshot_hash IS DISTINCT FROM expected_hash THEN
        RAISE EXCEPTION 'PDF does not identify this booked snapshot' USING ERRCODE='23514';
    END IF;
    INSERT INTO booked_invoice_sample_pdfs(organization_id,draft_id,language,file_name,snapshot_hash,payload,captured_by)
        VALUES(p_org,p_draft,p_language,p_file_name,p_snapshot_hash,p_payload,p_actor)
        ON CONFLICT(organization_id,draft_id,language) DO NOTHING;
    SELECT a.* INTO STRICT persisted FROM booked_invoice_sample_pdfs a
        WHERE (a.organization_id,a.draft_id,a.language)=(p_org,p_draft,p_language);
    IF persisted.payload IS DISTINCT FROM p_payload OR persisted.snapshot_hash IS DISTINCT FROM p_snapshot_hash THEN
        RAISE EXCEPTION 'Sample already archived with different bytes' USING ERRCODE='23505';
    END IF;
    RETURN persisted.sha256;
END;
$$;
