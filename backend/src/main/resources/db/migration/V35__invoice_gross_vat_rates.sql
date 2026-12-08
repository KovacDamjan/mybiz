-- Gross-priced domestic invoice drafts. Existing drafts and documents are not migrated to gross pricing.
ALTER TABLE invoice_drafts ADD COLUMN prices_include_vat boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT invoice_draft_single_vat_price_mode CHECK (NOT (prices_include_vat AND domestic_standard_vat));

CREATE TABLE invoice_vat_rates (
    code text PRIMARY KEY,
    percent numeric(4,2),
    display_order integer NOT NULL UNIQUE,
    CHECK (percent IS NULL OR percent > 0 AND percent < 100)
);
INSERT INTO invoice_vat_rates(code,percent,display_order) VALUES
    ('STANDARD_22',22,1),('REDUCED_9_5',9.5,2),('SUPER_REDUCED_5',5,3),
    ('SMALL_BUSINESS_EXEMPT',NULL,4);
ALTER TABLE products ADD COLUMN vat_rate_code text REFERENCES invoice_vat_rates(code);
ALTER TABLE invoice_draft_lines ADD COLUMN vat_rate_code text REFERENCES invoice_vat_rates(code);

-- Round discounted cumulative gross at each line boundary to distribute cents exactly.
-- Back VAT out of each rate's aggregate gross, round VAT to cents, and use gross minus VAT as net.
CREATE FUNCTION gross_invoice_amounts(p_org uuid,p_draft uuid,force_exempt boolean) RETURNS jsonb
LANGUAGE sql STABLE AS $$
    WITH inputs AS (
        SELECT l.position,l.amount,d.document_discount,
           CASE WHEN force_exempt THEN 'SMALL_BUSINESS_EXEMPT' ELSE l.vat_rate_code END AS code
        FROM invoice_draft_lines l JOIN invoice_drafts d ON (d.organization_id,d.id)=(l.organization_id,l.draft_id)
        WHERE d.organization_id=p_org AND d.id=p_draft
    ), allocated AS (
        SELECT code,
            round(sum(amount) OVER (ORDER BY position)*(100-document_discount)/100,2)
            - round((sum(amount) OVER (ORDER BY position)-amount)*(100-document_discount)/100,2) AS gross
        FROM inputs
    ), rates AS (
        SELECT a.code,r.percent,r.display_order,sum(a.gross) AS gross,
            round(sum(a.gross)*coalesce(r.percent,0)/(100+coalesce(r.percent,0)),2) AS vat
        FROM allocated a LEFT JOIN invoice_vat_rates r ON r.code=a.code GROUP BY a.code,r.percent,r.display_order
    )
    SELECT CASE WHEN count(*)>0 AND count(code)=count(*) THEN jsonb_build_object(
        'pricesIncludeVat',true,'netTotal',sum(gross-vat)::text,'vatAmount',sum(vat)::text,
        'vatBreakdown',jsonb_agg(jsonb_build_object('code',code,'rate',trim_scale(percent)::text,
            'gross',gross::text,'vat',vat::text,'net',(gross-vat)::text) ORDER BY display_order)
    ) END FROM rates;
$$;

ALTER FUNCTION build_reviewed_invoice_snapshot(uuid,uuid,bigint,date) RENAME TO build_legacy_reviewed_invoice_snapshot;
CREATE FUNCTION build_reviewed_invoice_snapshot(p_org uuid,p_draft uuid,p_version bigint,issue_day date) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE
    draft invoice_drafts%ROWTYPE;
    vat invoice_vat_attestations%ROWTYPE;
    payload jsonb;
    amounts jsonb;
BEGIN
    SELECT d.* INTO draft FROM invoice_drafts d WHERE d.organization_id=p_org AND d.id=p_draft;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;
    IF NOT draft.prices_include_vat THEN
        RETURN build_legacy_reviewed_invoice_snapshot(p_org,p_draft,p_version,issue_day);
    END IF;
    IF p_version IS NULL OR draft.version<>p_version OR EXISTS (
        SELECT 1 FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft
        UNION ALL
        SELECT 1 FROM test_invoice_issuances t WHERE t.organization_id=p_org AND t.draft_id=p_draft
    ) THEN RAISE EXCEPTION 'Draft unavailable for review' USING ERRCODE='23514'; END IF;
    IF issue_day IS NULL OR draft.invoice_date<>issue_day OR draft.service_date IS NULL OR draft.service_date>issue_day
        OR draft.due_date<issue_day OR draft.total<=0 THEN
        RAISE EXCEPTION 'Draft dates or total are not ready' USING ERRCODE='23514';
    END IF;

    SELECT v.* INTO vat FROM invoice_vat_attestations v
        WHERE v.organization_id=p_org ORDER BY v.id DESC LIMIT 1;
    IF vat.status='SI_SMALL_BUSINESS_EXEMPT' THEN
        payload := build_official_invoice_snapshot(p_org,p_draft,p_version,issue_day);
        amounts := gross_invoice_amounts(p_org,p_draft,true);
        IF amounts IS NULL THEN RAISE EXCEPTION 'Missing gross invoice lines' USING ERRCODE='23514'; END IF;
        RETURN payload || amounts || jsonb_build_object('lines', (
            SELECT jsonb_agg(line || jsonb_build_object('vatRateCode','SMALL_BUSINESS_EXEMPT') ORDER BY ord)
            FROM jsonb_array_elements(payload->'lines') WITH ORDINALITY AS item(line,ord)
        ));
    END IF;
    IF vat.status IS DISTINCT FROM 'OTHER' OR vat.furs_status IS DISTINCT FROM 'IDENTIFIED'
        OR vat.furs_tax_number IS DISTINCT FROM (SELECT btrim(o.tax_number) FROM organizations o WHERE o.id=p_org) THEN
        RAISE EXCEPTION 'Full Slovenian VAT registration is required for this review' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT 1 FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft
        AND (l.vat_rate_code IS NULL OR l.vat_rate_code='SMALL_BUSINESS_EXEMPT')) THEN
        RAISE EXCEPTION 'A supported VAT rate is required on every line' USING ERRCODE='23514';
    END IF;
    amounts := gross_invoice_amounts(p_org,p_draft,false);
    IF amounts IS NULL THEN RAISE EXCEPTION 'Missing gross invoice lines' USING ERRCODE='23514'; END IF;

    SELECT jsonb_build_object(
        'schemaVersion',1,'mode','GROSS_REVIEW','currency','EUR','paymentMethod','BANK_TRANSFER',
        'issuedOn',issue_day,'serviceDate',draft.service_date,'dueDate',draft.due_date,
        'notes',draft.notes,'total',draft.total::text,'documentDiscount',draft.document_discount::text,
        'vatStatus','SI_DOMESTIC_SERVICE_GROSS','vatAttestationId',vat.id,
        'sellerVatNumber','SI'||vat.furs_tax_number,
        'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
            'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number,'iban',o.iban),
        'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
            'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number),
        'lines',(SELECT jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
            'vatRateCode',l.vat_rate_code,'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text)
            ORDER BY l.position) FROM invoice_draft_lines l WHERE l.organization_id=p_org AND l.draft_id=p_draft)
    ) || amounts || document_logo_reference(o.document_logo_digest)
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


CREATE OR REPLACE FUNCTION reject_standard_vat_live_booking() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoice_drafts d WHERE d.organization_id=NEW.organization_id AND d.id=NEW.draft_id AND d.domestic_standard_vat)
        AND (NEW.live_review_fingerprint IS NULL OR NEW.snapshot->>'vatStatus' IS DISTINCT FROM 'SI_STANDARD_SERVICE_NET') THEN
        RAISE EXCEPTION 'Standard-rate domestic VAT requires the live booking workflow' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT 1 FROM invoice_drafts d WHERE d.organization_id=NEW.organization_id AND d.id=NEW.draft_id AND d.prices_include_vat)
        AND (NEW.live_review_fingerprint IS NULL OR NEW.snapshot->>'pricesIncludeVat' IS DISTINCT FROM 'true'
            OR coalesce(NEW.snapshot->>'vatStatus','') NOT IN ('SI_DOMESTIC_SERVICE_GROSS','SI_SMALL_BUSINESS_EXEMPT')) THEN
        RAISE EXCEPTION 'Gross priced drafts require the live booking workflow' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION reject_gross_vat_test_issue() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoice_drafts d WHERE d.organization_id=NEW.organization_id AND d.id=NEW.draft_id AND d.prices_include_vat) THEN
        RAISE EXCEPTION 'Gross priced drafts require the live booking workflow' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER invoice_gross_reject_test_issue BEFORE INSERT ON test_invoice_issuances
    FOR EACH ROW EXECUTE FUNCTION reject_gross_vat_test_issue();
