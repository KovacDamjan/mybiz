-- A draft credit note has no invoice number or financial effect.
CREATE TABLE credit_note_drafts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    official_source_id uuid,
    test_source_id uuid,
    reason text NOT NULL CHECK (char_length(btrim(reason)) BETWEEN 1 AND 1000),
    credit_total numeric(24,2) NOT NULL CHECK (credit_total > 0),
    version bigint NOT NULL CHECK (version >= 1),
    created_by uuid NOT NULL REFERENCES users(id),
    updated_by uuid NOT NULL REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,id),
    CHECK (num_nonnulls(official_source_id,test_source_id) = 1),
    FOREIGN KEY (organization_id,official_source_id) REFERENCES official_invoices(organization_id,draft_id),
    FOREIGN KEY (organization_id,test_source_id) REFERENCES test_invoice_issuances(organization_id,draft_id)
);
CREATE INDEX credit_drafts_by_org ON credit_note_drafts(organization_id,updated_at DESC,id);
CREATE INDEX credit_drafts_by_official_source ON credit_note_drafts(organization_id,official_source_id) WHERE official_source_id IS NOT NULL;
CREATE INDEX credit_drafts_by_test_source ON credit_note_drafts(organization_id,test_source_id) WHERE test_source_id IS NOT NULL;
CREATE TABLE credit_note_draft_lines (
    organization_id uuid NOT NULL,
    credit_draft_id uuid NOT NULL,
    source_position integer NOT NULL CHECK (source_position >= 0),
    credited_quantity numeric(12,4) NOT NULL CHECK (credited_quantity > 0),
    credit_amount numeric(24,2) NOT NULL CHECK (credit_amount >= 0),
    PRIMARY KEY (organization_id,credit_draft_id,source_position),
    FOREIGN KEY (organization_id,credit_draft_id) REFERENCES credit_note_drafts(organization_id,id) ON DELETE CASCADE
);

CREATE FUNCTION protect_credit_draft_source() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.organization_id IS DISTINCT FROM OLD.organization_id
       OR NEW.official_source_id IS DISTINCT FROM OLD.official_source_id
       OR NEW.test_source_id IS DISTINCT FROM OLD.test_source_id THEN
        RAISE EXCEPTION 'A correction draft source is immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER credit_draft_source_locked BEFORE UPDATE ON credit_note_drafts
FOR EACH ROW EXECUTE FUNCTION protect_credit_draft_source();
