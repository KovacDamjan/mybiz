ALTER TABLE invoice_drafts ADD COLUMN service_date date
    CHECK (service_date IS NULL OR (service_date >= DATE '1900-01-01' AND service_date <= invoice_date));
