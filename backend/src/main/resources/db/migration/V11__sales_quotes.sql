-- Quotes are not invoices and cannot enter either issuance ledger.
CREATE TABLE sales_quotes (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    partner_id uuid NOT NULL,
    quote_date date NOT NULL,
    valid_through date NOT NULL CHECK (valid_through >= quote_date),
    notes text NOT NULL DEFAULT '',
    document_discount numeric(5,2) NOT NULL CHECK (document_discount BETWEEN 0 AND 100),
    total numeric(24,2) NOT NULL CHECK (total >= 0),
    version bigint NOT NULL CHECK (version >= 1),
    updated_at timestamptz NOT NULL DEFAULT now(),
    converted_draft_id uuid,
    UNIQUE (organization_id,id),
    UNIQUE (organization_id,converted_draft_id),
    FOREIGN KEY (organization_id,partner_id) REFERENCES business_partners(organization_id,id),
    FOREIGN KEY (organization_id,converted_draft_id) REFERENCES invoice_drafts(organization_id,id)
);
CREATE INDEX sales_quotes_org_updated ON sales_quotes(organization_id,updated_at DESC,id);
CREATE TABLE sales_quote_lines (
    organization_id uuid NOT NULL,
    quote_id uuid NOT NULL,
    position integer NOT NULL CHECK (position >= 0),
    product_id uuid,
    description text NOT NULL CHECK (length(trim(description)) > 0),
    unit varchar(20) NOT NULL,
    quantity numeric(12,4) NOT NULL CHECK (quantity > 0),
    price numeric(16,4) NOT NULL CHECK (price >= 0),
    discount numeric(5,2) NOT NULL CHECK (discount BETWEEN 0 AND 100),
    amount numeric(24,2) NOT NULL CHECK (amount >= 0),
    PRIMARY KEY (organization_id,quote_id,position),
    FOREIGN KEY (organization_id,quote_id) REFERENCES sales_quotes(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id,product_id) REFERENCES products(organization_id,id)
);
