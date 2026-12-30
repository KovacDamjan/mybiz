-- Separate numbered correction series; the document and exact PDF are one immutable row.
CREATE TABLE official_credit_sequences (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    issue_year integer NOT NULL,
    last_number bigint NOT NULL CHECK(last_number>0),
    PRIMARY KEY(organization_id,issue_year)
);
CREATE TABLE official_credit_notes (
    organization_id uuid NOT NULL,
    credit_draft_id uuid NOT NULL,
    source_id uuid NOT NULL,
    issue_year integer NOT NULL CHECK(issue_year BETWEEN 1900 AND 9999),
    sequence_number bigint NOT NULL CHECK(sequence_number>0),
    issued_on date NOT NULL CHECK(extract(year from issued_on)=issue_year),
    issued_by uuid NOT NULL REFERENCES users(id),
    source_version bigint NOT NULL CHECK(source_version>0),
    review_fingerprint text NOT NULL CHECK(review_fingerprint ~ '^[0-9a-f]{64}$'),
    language text NOT NULL CHECK(language IN ('sl','en')),
    credit_total numeric(24,2) NOT NULL CHECK(credit_total>0),
    snapshot jsonb NOT NULL CHECK(jsonb_typeof(snapshot)='object'),
    file_name text NOT NULL,
    payload bytea NOT NULL CHECK(octet_length(payload) BETWEEN 100 AND 5000000 AND substring(payload from 1 for 5)=convert_to('%PDF-','UTF8')),
    sha256 text GENERATED ALWAYS AS (encode(sha256(payload),'hex')) STORED,
    PRIMARY KEY(organization_id,credit_draft_id),
    UNIQUE(organization_id,issue_year,sequence_number),
    FOREIGN KEY(organization_id,credit_draft_id) REFERENCES credit_note_drafts(organization_id,id),
    FOREIGN KEY(organization_id,source_id) REFERENCES official_invoice_originals(organization_id,draft_id)
);
CREATE INDEX official_credit_source_idx ON official_credit_notes(organization_id,source_id);
CREATE TRIGGER official_credit_immutable BEFORE UPDATE OR DELETE ON official_credit_notes
    FOR EACH ROW EXECUTE FUNCTION reject_invoice_compliance_mutation();

CREATE FUNCTION protect_posted_credit_draft() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    org uuid;
    draft uuid;
BEGIN
    IF TG_TABLE_NAME='credit_note_drafts' THEN
        org:=OLD.organization_id; draft:=OLD.id;
    ELSIF TG_OP='INSERT' THEN
        org:=NEW.organization_id; draft:=NEW.credit_draft_id;
    ELSE
        org:=OLD.organization_id; draft:=OLD.credit_draft_id;
    END IF;
    IF EXISTS (SELECT 1 FROM official_credit_notes c WHERE c.organization_id=org AND c.credit_draft_id=draft) THEN
        RAISE EXCEPTION 'Issued credit notes are immutable' USING ERRCODE='23514';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER posted_credit_draft_locked BEFORE UPDATE OR DELETE ON credit_note_drafts
    FOR EACH ROW EXECUTE FUNCTION protect_posted_credit_draft();
CREATE TRIGGER posted_credit_lines_locked BEFORE INSERT OR UPDATE OR DELETE ON credit_note_draft_lines
    FOR EACH ROW EXECUTE FUNCTION protect_posted_credit_draft();

CREATE FUNCTION check_credit_source_link() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM credit_note_drafts d JOIN official_invoice_originals o
        ON o.organization_id=d.organization_id AND o.draft_id=d.official_source_id
        WHERE d.organization_id=NEW.organization_id AND d.id=NEW.credit_draft_id
          AND d.official_source_id=NEW.source_id AND d.version=NEW.source_version
          AND o.sha256=NEW.snapshot->>'originalPdfHash'
    ) THEN RAISE EXCEPTION 'Credit source or version changed' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER official_credit_source_check BEFORE INSERT ON official_credit_notes
    FOR EACH ROW EXECUTE FUNCTION check_credit_source_link();

-- Keep the original invoice amount and received cash independently visible.
-- A correction can reduce an invoice below the amount already received; never
-- rewrite a receipt or represent that difference as an executed refund.
CREATE OR REPLACE VIEW receivable_balances AS
SELECT i.*, coalesce(a.paid_total,0.00) as paid_total,
       greatest(i.invoice_total-coalesce(c.credited_total,0.00)-coalesce(a.paid_total,0.00),0.00) as open_total,
       coalesce(c.credited_total,0.00) as credited_total,
       greatest(coalesce(a.paid_total,0.00)-(i.invoice_total-coalesce(c.credited_total,0.00)),0.00) as overpaid_total
FROM receivable_sources i
LEFT JOIN (
    SELECT a.organization_id,a.source_mode,a.invoice_id,sum(a.amount) as paid_total
    FROM payment_allocations a JOIN payment_receipts p ON p.organization_id=a.organization_id AND p.id=a.payment_id
    WHERE p.voided_at IS NULL GROUP BY a.organization_id,a.source_mode,a.invoice_id
) a ON a.organization_id=i.organization_id AND a.source_mode=i.source_mode AND a.invoice_id=i.invoice_id
LEFT JOIN (
    SELECT organization_id,source_id,sum(credit_total) as credited_total FROM official_credit_notes GROUP BY 1,2
) c ON i.source_mode='OFFICIAL' AND c.organization_id=i.organization_id AND c.source_id=i.invoice_id
WHERE i.invoice_total>0;

-- Document evidence is not a recognition or cash-receipt decision.
CREATE VIEW official_revenue_documents AS
SELECT s.organization_id,s.invoice_id,s.reference,s.buyer,s.issued_on,s.invoice_total as gross_total,
       coalesce((i.snapshot->>'netTotal')::numeric(24,2),s.invoice_total) as net_total,
       i.snapshot->>'serviceDate' as service_on,
       coalesce(nullif(i.snapshot->>'serviceStartDate',''),i.snapshot->>'serviceDate') as service_start,
       'ISSUED_INVOICE'::text as kind,i.sequence_number
FROM receivable_sources s JOIN official_invoices i ON i.organization_id=s.organization_id AND i.draft_id=s.invoice_id
WHERE s.source_mode='OFFICIAL'
UNION ALL
SELECT c.organization_id,c.credit_draft_id,'CN-'||c.issue_year||'-'||c.sequence_number,
       i.snapshot#>>'{buyer,name}',c.issued_on,-c.credit_total,-c.credit_total,
       i.snapshot->>'serviceDate',coalesce(nullif(i.snapshot->>'serviceStartDate',''),i.snapshot->>'serviceDate'),'CREDIT_NOTE',c.sequence_number
FROM official_credit_notes c JOIN official_invoices i ON i.organization_id=c.organization_id AND i.draft_id=c.source_id;
