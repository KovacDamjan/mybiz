-- New live issue requests must explicitly confirm the supported recipient/payment
-- route. Earlier issued snapshots and original PDF bytes remain unchanged.
-- No downgrade of the backend against this migrated database is supported.
DROP FUNCTION book_live_invoice(uuid,uuid,bigint,uuid,text,text);

CREATE FUNCTION book_live_invoice(p_org uuid, p_draft uuid, p_version bigint, p_actor uuid, p_review text,p_language text,p_recipient_route text,p_payment_method text)
RETURNS TABLE(issue_year integer, sequence_number bigint, issued_on date)
LANGUAGE plpgsql AS $$
DECLARE
    existing official_invoices%ROWTYPE;
    payload jsonb;
    issue_day date;
    next_number bigint;
BEGIN
    -- Owner attestation is explicit and bound to this immutable issue. Unknown,
    -- public-budget/structured-only recipients and cash/card are unsupported.
    IF p_recipient_route IS DISTINCT FROM 'PRIVATE_BUSINESS_CONFIRMED'
       OR p_payment_method IS DISTINCT FROM 'BANK_TRANSFER' THEN
        RAISE EXCEPTION 'Unsupported or unconfirmed invoice route' USING ERRCODE='23514';
    END IF;
    IF p_language NOT IN ('sl','en') OR p_language IS NULL THEN
        RAISE EXCEPTION 'Invalid invoice language' USING ERRCODE='23514';
    END IF;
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
        IF existing.live_review_fingerprint IS NULL OR p_version IS DISTINCT FROM existing.source_version
            OR p_review IS DISTINCT FROM existing.live_review_fingerprint
            OR p_language IS DISTINCT FROM existing.live_language THEN
            RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
        END IF;
        RETURN QUERY SELECT existing.issue_year,existing.sequence_number,existing.issued_on;
        RETURN;
    END IF;
    issue_day := (clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    payload := build_reviewed_invoice_snapshot(p_org,p_draft,p_version,issue_day);
    IF p_review IS DISTINCT FROM official_invoice_review_fingerprint(p_org,p_draft,p_version,payload) THEN
        RAISE EXCEPTION 'Invoice review changed' USING ERRCODE='23514';
    END IF;

    INSERT INTO official_invoice_sequences AS s(organization_id,issue_year,last_number)
        VALUES(p_org,extract(year from issue_day)::integer,1)
        ON CONFLICT ON CONSTRAINT official_invoice_sequences_pkey
        DO UPDATE SET last_number=s.last_number+1
        RETURNING last_number INTO next_number;

    INSERT INTO official_invoices(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,vat_attestation_id,snapshot,live_review_fingerprint,live_language)
        VALUES(p_org,p_draft,extract(year from issue_day)::integer,next_number,issue_day,p_actor,p_version,(payload->>'vatAttestationId')::bigint,
           payload || jsonb_build_object('mode','OFFICIAL',
               'recipientRoute',p_recipient_route,'paymentMethodConfirmed',p_payment_method),p_review,p_language);
    RETURN QUERY SELECT extract(year from issue_day)::integer,next_number,issue_day;
END;
$$;
