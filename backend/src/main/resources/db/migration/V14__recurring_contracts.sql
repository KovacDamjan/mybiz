CREATE TABLE recurring_contracts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    partner_id uuid NOT NULL,
    title text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 160),
    starts_on date NOT NULL,
    ends_on date CHECK (ends_on IS NULL OR ends_on >= starts_on),
    interval_months integer NOT NULL CHECK (interval_months IN (1,3,6,12)),
    active boolean NOT NULL DEFAULT false,
    next_due_on date CHECK (next_due_on IS NULL OR next_due_on >= starts_on),
    notes text NOT NULL DEFAULT '',
    document_discount numeric(5,2) NOT NULL CHECK (document_discount BETWEEN 0 AND 100),
    total numeric(24,2) NOT NULL CHECK (total > 0),
    version bigint NOT NULL CHECK (version >= 1),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,id),
    FOREIGN KEY (organization_id,partner_id) REFERENCES business_partners(organization_id,id)
);
CREATE INDEX recurring_contracts_list ON recurring_contracts(organization_id,updated_at DESC,id);
CREATE INDEX recurring_contracts_due ON recurring_contracts(next_due_on,id) WHERE active;

CREATE TABLE recurring_contract_lines (
    organization_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    position integer NOT NULL CHECK (position >= 0),
    product_id uuid,
    description text NOT NULL CHECK (length(trim(description)) > 0),
    unit varchar(20) NOT NULL,
    quantity numeric(12,4) NOT NULL CHECK (quantity > 0),
    price numeric(16,4) NOT NULL CHECK (price >= 0),
    discount numeric(5,2) NOT NULL CHECK (discount BETWEEN 0 AND 100),
    amount numeric(24,2) NOT NULL CHECK (amount >= 0),
    PRIMARY KEY (organization_id,contract_id,position),
    FOREIGN KEY (organization_id,contract_id) REFERENCES recurring_contracts(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id,product_id) REFERENCES products(organization_id,id)
);

CREATE TABLE recurring_invoice_runs (
    organization_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    period_on date NOT NULL,
    draft_id uuid NOT NULL,
    template_version bigint NOT NULL CHECK (template_version >= 1),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,contract_id,period_on),
    UNIQUE (organization_id,draft_id),
    FOREIGN KEY (organization_id,contract_id) REFERENCES recurring_contracts(organization_id,id),
    FOREIGN KEY (organization_id,draft_id) REFERENCES invoice_drafts(organization_id,id)
);

CREATE FUNCTION protect_recurring_run_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Recurring draft history is immutable' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER recurring_runs_immutable BEFORE UPDATE OR DELETE ON recurring_invoice_runs
FOR EACH ROW EXECUTE FUNCTION protect_recurring_run_history();
