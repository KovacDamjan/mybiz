CREATE INDEX invoice_drafts_partner_activity ON invoice_drafts(organization_id,partner_id,invoice_date DESC,id DESC);
CREATE INDEX quotes_partner_activity ON sales_quotes(organization_id,partner_id,quote_date DESC,id DESC);
CREATE INDEX contracts_partner_activity ON recurring_contracts(organization_id,partner_id,starts_on DESC,id DESC);
CREATE INDEX receipts_partner_activity ON payment_receipts(organization_id,partner_id,paid_on DESC,id DESC);
CREATE INDEX expenses_partner_activity ON incoming_expenses(organization_id,supplier_id,document_date DESC,id DESC);
