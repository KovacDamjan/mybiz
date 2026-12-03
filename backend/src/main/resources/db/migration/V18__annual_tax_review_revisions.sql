-- Working notes for an annual DDD-DDD review, not a return or a tax calculation.
CREATE TABLE annual_tax_review_revisions (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    tax_year integer NOT NULL CHECK (tax_year BETWEEN 1900 AND 9998),
    revision integer NOT NULL CHECK (revision > 0),
    request_id uuid NOT NULL,
    status text NOT NULL CHECK (status IN ('DRAFT','INPUTS_REVIEWED')),
    inputs jsonb NOT NULL CHECK (jsonb_typeof(inputs)='object' AND inputs @> '{"schemaVersion":1}'::jsonb),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,tax_year,revision),
    UNIQUE (organization_id,tax_year,request_id)
);

CREATE FUNCTION protect_annual_tax_review() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Annual tax review revisions are append-only' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER annual_tax_review_history BEFORE UPDATE OR DELETE ON annual_tax_review_revisions
FOR EACH ROW EXECUTE FUNCTION protect_annual_tax_review();
