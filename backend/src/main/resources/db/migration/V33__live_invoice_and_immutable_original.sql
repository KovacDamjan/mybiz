-- An issuance and its exact original PDF must commit together. Historical records are unchanged.
ALTER TABLE official_invoices
    ADD COLUMN live_review_fingerprint text,
    ADD COLUMN live_language text,
    ADD CONSTRAINT official_invoice_live_metadata_check CHECK (
        (live_review_fingerprint IS NULL AND live_language IS NULL)
        OR (live_review_fingerprint IS NOT NULL AND live_language IS NOT NULL
            AND live_review_fingerprint ~ '^[0-9a-f]{64}$' AND live_language IN ('sl','en'))
    );

CREATE TABLE official_invoice_originals (
    organization_id uuid NOT NULL,
    draft_id uuid NOT NULL,
    file_name text NOT NULL,
    payload bytea NOT NULL CHECK(octet_length(payload) BETWEEN 100 AND 5000000 AND substring(payload from 1 for 5)=convert_to('%PDF-','UTF8')),
    sha256 text GENERATED ALWAYS AS (encode(sha256(payload),'hex')) STORED,
    PRIMARY KEY (organization_id,draft_id),
    FOREIGN KEY (organization_id,draft_id) REFERENCES official_invoices(organization_id,draft_id)
);
CREATE TRIGGER official_invoice_originals_immutable BEFORE UPDATE OR DELETE ON official_invoice_originals
    FOR EACH ROW EXECUTE FUNCTION reject_invoice_compliance_mutation();

CREATE FUNCTION require_official_invoice_original() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.live_review_fingerprint IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM official_invoice_originals a WHERE a.organization_id=NEW.organization_id AND a.draft_id=NEW.draft_id
    ) THEN
        RAISE EXCEPTION 'An issued invoice must have its original PDF' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER official_invoice_requires_original AFTER INSERT ON official_invoices
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION require_official_invoice_original();

CREATE OR REPLACE FUNCTION reject_standard_vat_live_booking() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoice_drafts d WHERE d.organization_id=NEW.organization_id AND d.id=NEW.draft_id AND d.domestic_standard_vat)
        AND (NEW.live_review_fingerprint IS NULL OR NEW.snapshot->>'vatStatus' IS DISTINCT FROM 'SI_STANDARD_SERVICE_NET') THEN
        RAISE EXCEPTION 'Standard-rate domestic VAT requires the live booking workflow' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION book_live_invoice(p_org uuid, p_draft uuid, p_version bigint, p_actor uuid, p_review text,p_language text)
RETURNS TABLE(issue_year integer, sequence_number bigint, issued_on date)
LANGUAGE plpgsql AS $$
DECLARE
    existing official_invoices%ROWTYPE;
    payload jsonb;
    issue_day date;
    next_number bigint;
BEGIN
    IF p_language NOT IN ('sl','en') OR p_language IS NULL THEN
        RAISE EXCEPTION 'Invalid invoice language' USING ERRCODE='23514';
    END IF;
    -- Lock in this order: organization, draft, then the organization/year counter.
    -- NO KEY UPDATE permits foreign-key checks by concurrent test issuance.
    PERFORM 1 FROM organizations o WHERE o.id=p_org FOR NO KEY UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Organization unavailable' USING ERRCODE='42501'; END IF;
    PERFORM 1 FROM users u JOIN memberships m ON m.user_id=u.id
        WHERE u.id=p_actor AND u.enabled AND m.organization_id=p_org AND m.role='OWNER' FOR SHARE OF u,m;
    IF NOT FOUND THEN RAISE EXCEPTION 'Owner required' USING ERRCODE='42501'; END IF;

    PERFORM 1 FROM invoice_drafts d WHERE d.organization_id=p_org AND d.id=p_draft FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;

    SELECT i.* INTO existing FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft;
    IF FOUND THEN
        IF existing.live_review_fingerprint IS NULL OR p_version IS DISTINCT FROM existing.source_version
            OR p_review IS DISTINCT FROM existing.live_review_fingerprint
            OR p_language IS DISTINCT FROM existing.live_language THEN
            RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
        END IF;
        RETURN QUERY SELECT existing.issue_year,existing.sequence_number,existing.issued_on;
        RETURN;
    END IF;
    issue_day := (clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    payload := build_reviewed_invoice_snapshot(p_org,p_draft,p_version,issue_day);
    IF p_review IS DISTINCT FROM official_invoice_review_fingerprint(p_org,p_draft,p_version,payload) THEN
        RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
    END IF;

    INSERT INTO official_invoice_sequences AS s(organization_id,issue_year,last_number)
        VALUES(p_org,extract(year from issue_day)::integer,1)
        ON CONFLICT ON CONSTRAINT official_invoice_sequences_pkey
        DO UPDATE SET last_number=s.last_number+1
        RETURNING last_number INTO next_number;

    INSERT INTO official_invoices(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,vat_attestation_id,snapshot,live_review_fingerprint,live_language)
        VALUES(p_org,p_draft,extract(year from issue_day)::integer,next_number,issue_day,p_actor,p_version,(payload->>'vatAttestationId')::bigint,
           payload || jsonb_build_object('mode','OFFICIAL'),p_review,p_language);
    RETURN QUERY SELECT extract(year from issue_day)::integer,next_number,issue_day;
END;
$$;
