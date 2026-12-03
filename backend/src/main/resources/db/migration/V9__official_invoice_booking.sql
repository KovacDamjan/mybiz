-- Internal transaction only. There is intentionally no HTTP entry point.
CREATE FUNCTION valid_si_invoice_iban(raw text) RETURNS boolean
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE
    normalized text := upper(replace(raw,' ',''));
    reordered text;
    ch text;
    modulo integer := 0;
BEGIN
    IF normalized !~ '^SI[0-9]{17}$' THEN RETURN false; END IF;
    reordered := substr(normalized,5) || '2818' || substr(normalized,3,2);
    FOR i IN 1..length(reordered) LOOP
        ch := substr(reordered,i,1);
        modulo := (modulo*10 + ch::integer) % 97;
    END LOOP;
    RETURN modulo=1;
END;
$$;

CREATE FUNCTION book_official_invoice(p_org uuid, p_draft uuid, p_version bigint, p_actor uuid)
RETURNS TABLE(issue_year integer, sequence_number bigint, issued_on date)
LANGUAGE plpgsql AS $$
DECLARE
    draft invoice_drafts%ROWTYPE;
    vat invoice_vat_attestations%ROWTYPE;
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

    SELECT d.* INTO draft FROM invoice_drafts d WHERE d.organization_id=p_org AND d.id=p_draft FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;

    SELECT i.* INTO existing FROM official_invoices i WHERE i.organization_id=p_org AND i.draft_id=p_draft;
    IF FOUND THEN RETURN QUERY SELECT existing.issue_year,existing.sequence_number,existing.issued_on; RETURN; END IF;
    IF p_version IS NULL OR draft.version<>p_version THEN
        RAISE EXCEPTION 'Draft version changed' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT 1 FROM test_invoice_issuances t WHERE t.organization_id=p_org AND t.draft_id=p_draft) THEN
        RAISE EXCEPTION 'Test-issued draft cannot be used for official issuance' USING ERRCODE='23514';
    END IF;

    issue_day := (clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    IF draft.invoice_date<>issue_day OR draft.service_date IS NULL OR draft.service_date>issue_day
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

    INSERT INTO official_invoice_sequences AS s(organization_id,issue_year,last_number)
        VALUES(p_org,extract(year from issue_day)::integer,1)
        ON CONFLICT ON CONSTRAINT official_invoice_sequences_pkey
        DO UPDATE SET last_number=s.last_number+1
        RETURNING last_number INTO next_number;

    INSERT INTO official_invoices(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,vat_attestation_id,snapshot)
        VALUES(p_org,p_draft,extract(year from issue_day)::integer,next_number,issue_day,p_actor,p_version,vat.id,payload);
    RETURN QUERY SELECT extract(year from issue_day)::integer,next_number,issue_day;
END;
$$;

CREATE FUNCTION prevent_booked_draft_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    org_id uuid;
    source_id uuid;
BEGIN
    IF TG_TABLE_NAME='invoice_drafts' THEN org_id:=OLD.organization_id;source_id:=OLD.id;
    ELSIF TG_OP='INSERT' THEN org_id:=NEW.organization_id;source_id:=NEW.draft_id;
    ELSE org_id:=OLD.organization_id;source_id:=OLD.draft_id; END IF;
    -- Serialize direct line edits with the booking transaction.
    IF TG_TABLE_NAME='invoice_draft_lines' THEN
        PERFORM 1 FROM invoice_drafts d WHERE d.organization_id=org_id AND d.id=source_id FOR UPDATE;
        IF TG_OP='UPDATE' AND (NEW.organization_id<>org_id OR NEW.draft_id<>source_id) THEN
            RAISE EXCEPTION 'Cannot move a draft line between drafts' USING ERRCODE='23514';
        END IF;
    END IF;
    IF EXISTS(SELECT 1 FROM official_invoices i WHERE i.organization_id=org_id AND i.draft_id=source_id) THEN
        RAISE EXCEPTION 'Booked invoice draft is locked' USING ERRCODE='23514';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER booked_invoice_draft_locked BEFORE UPDATE OR DELETE ON invoice_drafts
    FOR EACH ROW EXECUTE FUNCTION prevent_booked_draft_mutation();
CREATE TRIGGER booked_invoice_lines_locked BEFORE INSERT OR UPDATE OR DELETE ON invoice_draft_lines
    FOR EACH ROW EXECUTE FUNCTION prevent_booked_draft_mutation();
