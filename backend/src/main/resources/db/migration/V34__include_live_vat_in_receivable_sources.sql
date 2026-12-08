-- The original eligibility predicate omitted RC15's real 22% invoices.
-- Keep official/test scope, supported currency and payment method, and gross
-- receivable amounts. Existing issued rows become visible without rewriting them.
CREATE OR REPLACE VIEW receivable_sources AS
SELECT i.organization_id,'OFFICIAL'::text as source_mode,i.draft_id as invoice_id,d.partner_id,
       i.issue_year::text||'-'||i.sequence_number::text as reference,i.issued_on,
       (i.snapshot->>'dueDate')::date as due_on,i.snapshot#>>'{buyer,name}' as buyer,
       (i.snapshot->>'total')::numeric(24,2) as invoice_total
FROM official_invoices i JOIN invoice_drafts d ON d.organization_id=i.organization_id AND d.id=i.draft_id
WHERE i.snapshot->>'schemaVersion'='1' AND i.snapshot->>'mode'='OFFICIAL'
  AND i.snapshot->>'currency'='EUR' AND i.snapshot->>'paymentMethod'='BANK_TRANSFER'
  AND i.snapshot#>>'{buyer,country}'='SI'
  AND (i.snapshot->>'vatStatus'='SI_SMALL_BUSINESS_EXEMPT'
       OR (i.snapshot->>'vatStatus' IN ('SI_STANDARD_SERVICE_NET','SI_DOMESTIC_SERVICE_GROSS')
           AND i.live_review_fingerprint IS NOT NULL))
UNION ALL
SELECT i.organization_id,'TEST',i.draft_id,d.partner_id,i.test_number,i.issued_on,
       (i.snapshot->>'dueDate')::date,i.snapshot#>>'{buyer,name}',(i.snapshot->>'total')::numeric(24,2)
FROM test_invoice_issuances i JOIN invoice_drafts d ON d.organization_id=i.organization_id AND d.id=i.draft_id
WHERE i.snapshot->>'schemaVersion'='1' AND i.snapshot->>'mode'='TEST'
  AND i.snapshot->>'currency'='EUR' AND i.snapshot->>'paymentMethod'='BANK_TRANSFER' AND i.snapshot#>>'{buyer,country}'='SI';
