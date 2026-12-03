-- Internal records of already received payments. There is no banking integration.
CREATE TABLE payment_receipts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    source_mode text NOT NULL CHECK (source_mode IN ('OFFICIAL','TEST')),
    partner_id uuid NOT NULL,
    payer_label text NOT NULL,
    paid_on date NOT NULL,
    amount numeric(24,2) NOT NULL CHECK (amount > 0),
    note text NOT NULL CHECK (char_length(note) <= 500),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    voided_by uuid REFERENCES users(id),
    voided_at timestamptz,
    void_reason text CHECK (char_length(btrim(void_reason)) BETWEEN 1 AND 300),
    UNIQUE (organization_id,id,source_mode),
    FOREIGN KEY (organization_id,partner_id) REFERENCES business_partners(organization_id,id),
    CHECK (num_nonnulls(voided_by,voided_at,void_reason) IN (0,3))
);
CREATE INDEX payment_receipts_lookup ON payment_receipts(organization_id,source_mode,paid_on DESC,id);

CREATE TABLE payment_allocations (
    organization_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    source_mode text NOT NULL,
    request_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    official_source_id uuid,
    test_source_id uuid,
    amount numeric(24,2) NOT NULL CHECK (amount > 0),
    allocated_by uuid NOT NULL REFERENCES users(id),
    allocated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,payment_id,request_id,invoice_id),
    FOREIGN KEY (organization_id,payment_id,source_mode) REFERENCES payment_receipts(organization_id,id,source_mode),
    FOREIGN KEY (organization_id,official_source_id) REFERENCES official_invoices(organization_id,draft_id),
    FOREIGN KEY (organization_id,test_source_id) REFERENCES test_invoice_issuances(organization_id,draft_id),
    CHECK ((source_mode='OFFICIAL' AND official_source_id IS NOT NULL AND official_source_id=invoice_id AND test_source_id IS NULL)
        OR (source_mode='TEST' AND test_source_id IS NOT NULL AND test_source_id=invoice_id AND official_source_id IS NULL))
);
CREATE INDEX payment_allocations_by_invoice ON payment_allocations(organization_id,source_mode,invoice_id);

CREATE VIEW receivable_sources AS
SELECT i.organization_id,'OFFICIAL'::text as source_mode,i.draft_id as invoice_id,d.partner_id,
       i.issue_year::text||'-'||i.sequence_number::text as reference,i.issued_on,
       (i.snapshot->>'dueDate')::date as due_on,i.snapshot#>>'{buyer,name}' as buyer,
       (i.snapshot->>'total')::numeric(24,2) as invoice_total
FROM official_invoices i JOIN invoice_drafts d ON d.organization_id=i.organization_id AND d.id=i.draft_id
WHERE i.snapshot->>'schemaVersion'='1' AND i.snapshot->>'mode'='OFFICIAL'
  AND i.snapshot->>'currency'='EUR' AND i.snapshot->>'paymentMethod'='BANK_TRANSFER'
  AND i.snapshot->>'vatStatus'='SI_SMALL_BUSINESS_EXEMPT' AND i.snapshot#>>'{buyer,country}'='SI'
UNION ALL
SELECT i.organization_id,'TEST',i.draft_id,d.partner_id,i.test_number,i.issued_on,
       (i.snapshot->>'dueDate')::date,i.snapshot#>>'{buyer,name}',(i.snapshot->>'total')::numeric(24,2)
FROM test_invoice_issuances i JOIN invoice_drafts d ON d.organization_id=i.organization_id AND d.id=i.draft_id
WHERE i.snapshot->>'schemaVersion'='1' AND i.snapshot->>'mode'='TEST'
  AND i.snapshot->>'currency'='EUR' AND i.snapshot->>'paymentMethod'='BANK_TRANSFER' AND i.snapshot#>>'{buyer,country}'='SI';

CREATE VIEW receivable_balances AS
SELECT i.*, coalesce(a.paid_total,0.00) as paid_total, i.invoice_total-coalesce(a.paid_total,0.00) as open_total
FROM receivable_sources i
LEFT JOIN (
    SELECT a.organization_id,a.source_mode,a.invoice_id,sum(a.amount) as paid_total
    FROM payment_allocations a JOIN payment_receipts p ON p.organization_id=a.organization_id AND p.id=a.payment_id
    WHERE p.voided_at IS NULL GROUP BY a.organization_id,a.source_mode,a.invoice_id
) a ON a.organization_id=i.organization_id AND a.source_mode=i.source_mode AND a.invoice_id=i.invoice_id
WHERE i.invoice_total>0;

CREATE FUNCTION protect_payment_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='payment_receipts' AND TG_OP='UPDATE' THEN
        IF OLD.voided_at IS NULL AND NEW.voided_at IS NOT NULL
           AND (to_jsonb(NEW)-ARRAY['voided_at','voided_by','void_reason']) =
               (to_jsonb(OLD)-ARRAY['voided_at','voided_by','void_reason']) THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'Payment history is append-only except for one recorded void' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER payment_receipts_history BEFORE UPDATE OR DELETE ON payment_receipts
FOR EACH ROW EXECUTE FUNCTION protect_payment_history();
CREATE TRIGGER payment_allocations_history BEFORE UPDATE OR DELETE ON payment_allocations
FOR EACH ROW EXECUTE FUNCTION protect_payment_history();
