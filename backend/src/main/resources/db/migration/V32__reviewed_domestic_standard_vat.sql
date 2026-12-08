-- Explicit VAT treatment for reviewed, nonpayable documents. Never enable live numbering with it.
ALTER TABLE invoice_drafts ADD COLUMN domestic_standard_vat boolean NOT NULL DEFAULT false;

CREATE FUNCTION reject_standard_vat_live_booking() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoice_drafts d WHERE d.organization_id=NEW.organization_id AND d.id=NEW.draft_id AND d.domestic_standard_vat) THEN
        RAISE EXCEPTION 'Standard-rate domestic VAT production booking is not enabled' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER official_invoice_reject_standard_vat_review
    BEFORE INSERT ON official_invoices
    FOR EACH ROW EXECUTE FUNCTION reject_standard_vat_live_booking();

CREATE FUNCTION build_reviewed_invoice_snapshot(
    p_org uuid, p_draft uuid, p_version bigint, issue_day date
) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE
    draft invoice_drafts%ROWTYPE;
    vat invoice_vat_attestations%ROWTYPE;
    payload jsonb;
BEGIN
    SELECT d.* INTO draft FROM invoice_drafts d WHERE d.organization_id=p_org AND d.id=p_draft;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;
    IF EXISTS (SELECT 1 FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft) THEN
        RAISE EXCEPTION 'Official invoice already exists' USING ERRCODE='23514';
    END IF;
    IF NOT draft.domestic_standard_vat THEN
        RETURN build_official_invoice_snapshot(p_org,p_draft,p_version,issue_day);
    END IF;
    IF p_version IS NULL OR draft.version<>p_version THEN
        RAISE EXCEPTION 'Draft version changed' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT 1 FROM test_invoice_issuances t WHERE t.organization_id=p_org AND t.draft_id=p_draft) THEN
        RAISE EXCEPTION 'Test-issued draft cannot be used for official issuance' USING ERRCODE='23514';
    END IF;

    IF issue_day IS NULL OR draft.invoice_date<>issue_day OR draft.service_date IS NULL OR draft.service_date>issue_day
        OR draft.due_date<issue_day OR draft.total<=0 THEN
        RAISE EXCEPTION 'Draft dates or total are not ready' USING ERRCODE='23514';
    END IF;

    SELECT v.* INTO vat FROM invoice_vat_attestations v
        WHERE v.organization_id=p_org ORDER BY v.id DESC LIMIT 1;
    IF NOT FOUND OR vat.status<>'OTHER' OR vat.furs_status IS DISTINCT FROM 'IDENTIFIED'
        OR vat.furs_tax_number IS DISTINCT FROM (SELECT btrim(o.tax_number) FROM organizations o WHERE o.id=p_org) THEN
        RAISE EXCEPTION 'Full Slovenian VAT registration is required for this review' USING ERRCODE='23514';
    END IF;

    SELECT jsonb_build_object(
        'schemaVersion',1,'mode','VAT_REVIEW_ONLY','currency','EUR','paymentMethod','BANK_TRANSFER',
        'issuedOn',issue_day,'serviceDate',draft.service_date,'dueDate',draft.due_date,
        'notes',draft.notes,'total',(draft.total+round(draft.total*0.22,2))::text,'documentDiscount',draft.document_discount::text,
        'vatStatus','SI_STANDARD_SERVICE_NET','vatAttestationId',vat.id,'netTotal',draft.total::text,
        'vatRate','22','vatAmount',round(draft.total*0.22,2)::text,
        'sellerVatNumber','SI'||vat.furs_tax_number,
        'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
            'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number,'iban',o.iban),
        'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
            'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number),
        'lines',(SELECT jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
            'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text)
            ORDER BY l.position) FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft)
    ) || document_logo_reference(o.document_logo_digest)
      || CASE WHEN draft.service_start_date IS NULL THEN '{}'::jsonb
              ELSE jsonb_build_object('serviceStartDate',draft.service_start_date) END INTO payload
    FROM organizations o JOIN business_partners p ON p.organization_id=o.id AND p.id=draft.partner_id
    WHERE o.id=p_org AND p.active AND p.country='SI' AND p.kind IN ('CUSTOMER','BOTH')
        AND btrim(p.name)<>'' AND btrim(p.address)<>'' AND btrim(p.postal_code) ~ '^[1-9][0-9]{3}$' AND btrim(p.city)<>''
        AND btrim(o.legal_name)<>'' AND btrim(o.address)<>'' AND btrim(o.postal_code) ~ '^[1-9][0-9]{3}$' AND btrim(o.city)<>''
        AND btrim(o.tax_number) ~ '^[1-9][0-9]{7}$' AND valid_si_invoice_iban(btrim(o.iban))
        AND NOT EXISTS (
            SELECT 1 FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft
                AND l.amount<>round(l.quantity*l.price*(100-l.discount)/100,2)
        )
        AND draft.total=(
            SELECT round(sum(l.amount)*(100-draft.document_discount)/100,2)
            FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft
        );
    IF payload IS NULL THEN RAISE EXCEPTION 'Draft party or line details are not ready' USING ERRCODE='23514'; END IF;
    RETURN payload;
END;
$$;

