CREATE TABLE test_invoice_sequences (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    issue_year integer NOT NULL CHECK (issue_year BETWEEN 1900 AND 9999),
    last_number bigint NOT NULL CHECK (last_number > 0),
    PRIMARY KEY (organization_id, issue_year)
);

CREATE TABLE test_invoice_issuances (
    organization_id uuid NOT NULL,
    draft_id uuid NOT NULL,
    issue_year integer NOT NULL,
    sequence_number bigint NOT NULL CHECK (sequence_number > 0),
    test_number text GENERATED ALWAYS AS ('TEST-' || issue_year::text || '-' || sequence_number::text) STORED,
    issued_on date NOT NULL CHECK (extract(year from issued_on) = issue_year),
    issued_at timestamptz NOT NULL DEFAULT now(),
    issued_by uuid NOT NULL REFERENCES users(id),
    source_version bigint NOT NULL CHECK (source_version > 0),
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot) = 'object'),
    PRIMARY KEY (organization_id, draft_id),
    UNIQUE (organization_id, issue_year, sequence_number),
    FOREIGN KEY (organization_id, draft_id) REFERENCES invoice_drafts(organization_id,id),
    FOREIGN KEY (organization_id, issue_year) REFERENCES test_invoice_sequences(organization_id,issue_year)
);

CREATE FUNCTION reject_test_invoice_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Test invoice issuance is immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER test_invoice_immutable
    BEFORE UPDATE OR DELETE ON test_invoice_issuances
    FOR EACH ROW EXECUTE FUNCTION reject_test_invoice_mutation();
