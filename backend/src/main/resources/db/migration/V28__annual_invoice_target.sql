CREATE TABLE annual_invoice_targets (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    target_year integer NOT NULL CHECK (target_year BETWEEN 1900 AND 9998),
    revision integer NOT NULL CHECK (revision > 0),
    target_amount numeric(14,2) CHECK (target_amount BETWEEN 0 AND 999999999999.99),
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES users(id),
    PRIMARY KEY (organization_id,target_year)
);
