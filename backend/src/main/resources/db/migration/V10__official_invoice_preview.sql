-- Shared validation and data for the read-only preview and the internal booking transaction.
-- The prospective snapshot has no invoice number. It is not evidence that an invoice was issued.
CREATE FUNCTION build_official_invoice_snapshot(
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
    ) INTO payload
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

-- This fingerprint detects stale reviews; it is not authorization or proof of consent.
CREATE FUNCTION official_invoice_review_fingerprint(p_org uuid, p_draft uuid, p_version bigint, payload jsonb)
RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT encode(sha256(convert_to(jsonb_build_array(p_org,p_draft,p_version,payload)::text,'UTF8')),'hex');
$$;

DROP FUNCTION book_official_invoice(uuid,uuid,bigint,uuid);
CREATE FUNCTION book_official_invoice(p_org uuid, p_draft uuid, p_version bigint, p_actor uuid, p_review text)
RETURNS TABLE(issue_year integer, sequence_number bigint, issued_on date)
LANGUAGE plpgsql AS $$
DECLARE
    existing official_invoices%ROWTYPE;
    payload jsonb;
    issue_day date;
    next_number bigint;
BEGIN
    -- Lock in this order: organization, draft, then the organization/year counter.
    -- NO KEY UPDATE permits foreign-key checks by concurrent test issuance.
    PERFORM 1 FROM organizations o WHERE o.id=p_org FOR NO KEY UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Organization unavailable' USING ERRCODE='42501'; END IF;
    PERFORM 1 FROM users u JOIN memberships m ON m.user_id=u.id
        WHERE u.id=p_actor AND u.enabled AND m.organization_id=p_org AND m.role='OWNER' FOR SHARE OF u,m;
    IF NOT FOUND THEN RAISE EXCEPTION 'Owner required' USING ERRCODE='42501'; END IF;

    PERFORM 1 FROM invoice_drafts d WHERE d.organization_id=p_org AND d.id=p_draft FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;

    SELECT i.* INTO existing FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft;
    IF FOUND THEN
        IF p_version IS DISTINCT FROM existing.source_version OR
            p_review IS DISTINCT FROM official_invoice_review_fingerprint(p_org,p_draft,existing.source_version,existing.snapshot) THEN
            RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
        END IF;
        RETURN QUERY SELECT existing.issue_year,existing.sequence_number,existing.issued_on;
        RETURN;
    END IF;
    issue_day := (clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    payload := build_official_invoice_snapshot(p_org,p_draft,p_version,issue_day);
    IF p_review IS DISTINCT FROM official_invoice_review_fingerprint(p_org,p_draft,p_version,payload) THEN
        RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
    END IF;

    INSERT INTO official_invoice_sequences AS s(organization_id,issue_year,last_number)
        VALUES(p_org,extract(year from issue_day)::integer,1)
        ON CONFLICT ON CONSTRAINT official_invoice_sequences_pkey
        DO UPDATE SET last_number=s.last_number+1
        RETURNING last_number INTO next_number;

    INSERT INTO official_invoices(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,vat_attestation_id,snapshot)
        VALUES(p_org,p_draft,extract(year from issue_day)::integer,next_number,issue_day,p_actor,p_version,(payload->>'vatAttestationId')::bigint,payload);
    RETURN QUERY SELECT extract(year from issue_day)::integer,next_number,issue_day;
END;
$$;
