-- User-attested records only. These rows never represent an application send.
CREATE TABLE invoice_delivery_events (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    source_mode text NOT NULL CHECK (source_mode IN ('TEST','BOOKED')),
    invoice_id uuid NOT NULL,
    test_invoice_id uuid,
    official_invoice_id uuid,
    revision integer NOT NULL CHECK (revision>0),
    request_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('SENT','ACKNOWLEDGED','FAILED','CORRECTION')),
    channel text CHECK (channel IN ('EMAIL','HAND','POST','OTHER')),
    happened_on date,
    evidence text NOT NULL CHECK (char_length(btrim(evidence)) BETWEEN 1 AND 400),
    corrected_request_id uuid,
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (organization_id,source_mode,invoice_id,revision),
    UNIQUE (organization_id,source_mode,invoice_id,request_id),
    UNIQUE (organization_id,source_mode,invoice_id,corrected_request_id),
    FOREIGN KEY (organization_id,test_invoice_id) REFERENCES test_invoice_issuances(organization_id,draft_id),
    FOREIGN KEY (organization_id,official_invoice_id) REFERENCES official_invoices(organization_id,draft_id),
    FOREIGN KEY (organization_id,source_mode,invoice_id,corrected_request_id)
        REFERENCES invoice_delivery_events(organization_id,source_mode,invoice_id,request_id),
    CHECK ((source_mode='TEST' AND test_invoice_id IS NOT NULL AND test_invoice_id=invoice_id AND official_invoice_id IS NULL)
        OR (source_mode='BOOKED' AND official_invoice_id IS NOT NULL AND official_invoice_id=invoice_id AND test_invoice_id IS NULL)),
    CHECK ((kind='CORRECTION' AND channel IS NULL AND happened_on IS NULL AND corrected_request_id IS NOT NULL AND corrected_request_id<>request_id)
        OR (kind<>'CORRECTION' AND channel IS NOT NULL AND happened_on IS NOT NULL AND corrected_request_id IS NULL))
);
CREATE FUNCTION protect_invoice_delivery_events() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Invoice delivery evidence is append-only' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER invoice_delivery_history BEFORE UPDATE OR DELETE ON invoice_delivery_events
FOR EACH ROW EXECUTE FUNCTION protect_invoice_delivery_events();
