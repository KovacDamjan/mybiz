CREATE TABLE expense_categories (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    id uuid NOT NULL,
    name text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 100),
    active boolean NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    PRIMARY KEY (organization_id,id)
);
CREATE UNIQUE INDEX expense_categories_name ON expense_categories(organization_id,lower(name));

CREATE TABLE incoming_expenses (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    supplier_name text NOT NULL,
    category_id uuid NOT NULL,
    document_number text NOT NULL CHECK (char_length(document_number) <= 100),
    description text NOT NULL CHECK (char_length(btrim(description)) BETWEEN 1 AND 200),
    document_date date NOT NULL,
    due_date date CHECK (due_date >= document_date),
    gross_amount numeric(24,2) NOT NULL CHECK (gross_amount > 0),
    currency text NOT NULL CHECK (currency = 'EUR'),
    note text NOT NULL CHECK (char_length(note) <= 1000),
    version integer NOT NULL CHECK (version > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES users(id),
    archived_at timestamptz,
    archived_by uuid REFERENCES users(id),
    CHECK (num_nonnulls(archived_at,archived_by) IN (0,2)),
    PRIMARY KEY (organization_id,id),
    FOREIGN KEY (organization_id,supplier_id) REFERENCES business_partners(organization_id,id),
    FOREIGN KEY (organization_id,category_id) REFERENCES expense_categories(organization_id,id)
);
CREATE INDEX incoming_expenses_dates ON incoming_expenses(organization_id,(archived_at IS NOT NULL),document_date DESC,id);
CREATE UNIQUE INDEX incoming_expense_supplier_document ON incoming_expenses(organization_id,supplier_id,lower(document_number))
    WHERE archived_at IS NULL AND document_number <> '';

CREATE TABLE expense_attachments (
    organization_id uuid NOT NULL,
    expense_id uuid NOT NULL,
    id uuid NOT NULL,
    file_name text NOT NULL CHECK (char_length(file_name) BETWEEN 1 AND 120),
    media_type text NOT NULL CHECK (media_type IN ('application/pdf','image/jpeg','image/png')),
    sha256 text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,expense_id,id),
    FOREIGN KEY (organization_id,expense_id) REFERENCES incoming_expenses(organization_id,id)
);
