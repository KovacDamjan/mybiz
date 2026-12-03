-- Store each normalized logo once per organization. Documents carry its immutable digest.
CREATE TABLE document_logos (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    digest text NOT NULL,
    png bytea NOT NULL,
    PRIMARY KEY (organization_id,digest),
    CONSTRAINT document_logo_content CHECK (
        octet_length(png) BETWEEN 33 AND 400000
        AND substring(png FOR 8)=decode('89504e470d0a1a0a','hex')
        AND digest=encode(sha256(png),'hex')
    )
);
CREATE FUNCTION reject_document_logo_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Document logo versions are immutable' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER document_logos_immutable BEFORE UPDATE OR DELETE ON document_logos
    FOR EACH ROW EXECUTE FUNCTION reject_document_logo_mutation();
ALTER TABLE organizations ADD COLUMN document_logo_digest text;
ALTER TABLE organizations ADD FOREIGN KEY (id,document_logo_digest) REFERENCES document_logos(organization_id,digest);

CREATE FUNCTION document_logo_reference(digest text) RETURNS jsonb
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN digest IS NULL THEN '{}'::jsonb ELSE jsonb_build_object('logoDigest',digest) END;
$$;

-- Only PDF queries hydrate the binary. Never fetch the current logo for saved documents.
CREATE FUNCTION document_pdf_snapshot(p_org uuid, snapshot jsonb) RETURNS jsonb
LANGUAGE sql STABLE STRICT AS $$
    SELECT snapshot || coalesce(
        (SELECT jsonb_build_object('logoPng',encode(l.png,'base64'))
        FROM document_logos l WHERE l.organization_id=p_org AND l.digest=snapshot->>'logoDigest'),
        '{}'::jsonb);
$$;

-- Freeze the displayed seller and customer for a saved quote version. No bank details are copied.
CREATE OR REPLACE FUNCTION build_quote_party_snapshot(p_org uuid,p_partner uuid) RETURNS jsonb
LANGUAGE sql STABLE AS $$
    SELECT jsonb_build_object(
        'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
            'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number),
        'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
            'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number)
    ) || document_logo_reference(o.document_logo_digest)
    FROM organizations o JOIN business_partners p ON p.organization_id=o.id
    WHERE o.id=p_org AND p.id=p_partner;
$$;

-- Shared validation and data for the read-only preview and the internal booking transaction.
-- The prospective snapshot has no invoice number. It is not evidence that an invoice was issued.
CREATE OR REPLACE FUNCTION build_official_invoice_snapshot(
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
    IF NOT FOUND OR vat.status<>'SI_SMALL_BUSINESS_EXEMPT'
        OR issue_day NOT BETWEEN vat.valid_from AND vat.valid_through
        OR draft.service_date NOT BETWEEN vat.valid_from AND vat.valid_through THEN
        RAISE EXCEPTION 'VAT attestation does not cover this invoice' USING ERRCODE='23514';
    END IF;

    SELECT jsonb_build_object(
        'schemaVersion',1,'mode','OFFICIAL','currency','EUR','paymentMethod','BANK_TRANSFER',
        'issuedOn',issue_day,'serviceDate',draft.service_date,'dueDate',draft.due_date,
        'notes',draft.notes,'total',draft.total::text,'documentDiscount',draft.document_discount::text,
        'vatStatus',vat.status,'vatAttestationId',vat.id,
        'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
            'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number,'iban',o.iban),
        'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
            'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number),
        'lines',(SELECT jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
            'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text)
            ORDER BY l.position) FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft)
    ) || document_logo_reference(o.document_logo_digest) INTO payload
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

