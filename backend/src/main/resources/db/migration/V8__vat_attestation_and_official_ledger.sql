CREATE TABLE invoice_vat_attestations (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    status varchar(32) NOT NULL CHECK (status IN ('UNCONFIRMED','SI_SMALL_BUSINESS_EXEMPT','OTHER')),
    valid_from date,
    valid_through date,
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,id),
    CHECK (
        (status='SI_SMALL_BUSINESS_EXEMPT' AND valid_from IS NOT NULL AND valid_through IS NOT NULL AND valid_through>=valid_from)
        OR (status IN ('UNCONFIRMED','OTHER') AND valid_from IS NULL AND valid_through IS NULL)
    )
);
CREATE INDEX invoice_vat_attestations_latest ON invoice_vat_attestations(organization_id,id DESC);

-- Deliberately separate from test_invoice_sequences and test_invoice_issuances.
-- No HTTP route or application code may allocate these numbers until the live issue workflow is enabled.
CREATE TABLE official_invoice_sequences (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    issue_year integer NOT NULL CHECK (issue_year BETWEEN 1900 AND 9999),
    last_number bigint NOT NULL CHECK (last_number > 0),
    PRIMARY KEY (organization_id,issue_year)
);
CREATE TABLE official_invoices (
    organization_id uuid NOT NULL,
    draft_id uuid NOT NULL,
    issue_year integer NOT NULL,
    sequence_number bigint NOT NULL CHECK (sequence_number > 0),
    issued_on date NOT NULL CHECK (extract(year from issued_on)=issue_year),
    issued_at timestamptz NOT NULL DEFAULT now(),
    issued_by uuid NOT NULL REFERENCES users(id),
    source_version bigint NOT NULL CHECK (source_version > 0),
    vat_attestation_id bigint NOT NULL,
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot)='object'),
    PRIMARY KEY (organization_id,draft_id),
    UNIQUE (organization_id,issue_year,sequence_number),
    FOREIGN KEY (organization_id,draft_id) REFERENCES invoice_drafts(organization_id,id),
    FOREIGN KEY (organization_id,issue_year) REFERENCES official_invoice_sequences(organization_id,issue_year),
    FOREIGN KEY (organization_id,vat_attestation_id) REFERENCES invoice_vat_attestations(organization_id,id)
);

CREATE FUNCTION reject_invoice_compliance_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Invoice compliance history and official records are append-only' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER invoice_vat_attestations_append_only
    BEFORE UPDATE OR DELETE ON invoice_vat_attestations
    FOR EACH ROW EXECUTE FUNCTION reject_invoice_compliance_mutation();

CREATE TRIGGER official_invoice_immutable
    BEFORE UPDATE OR DELETE ON official_invoices
    FOR EACH ROW EXECUTE FUNCTION reject_invoice_compliance_mutation();
