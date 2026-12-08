-- All data and even successfully booked fixtures are rolled back. Run only on a disposable DB.
BEGIN;
DO $$
DECLARE
    org uuid:=gen_random_uuid();
    other_org uuid:=gen_random_uuid();
    owner_id uuid:=gen_random_uuid();
    viewer_id uuid:=gen_random_uuid();
    customer uuid:=gen_random_uuid();
    draft_a uuid:=gen_random_uuid();
    draft_b uuid:=gen_random_uuid();
    test_draft uuid:=gen_random_uuid();
    today date:=(clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    f record;
    retried record;
    s record;
    attestation bigint;
    document jsonb;
    preview jsonb;
    review_a text;
    review_b text;
BEGIN
    INSERT INTO organizations(id,legal_name,address,postal_code,city,tax_number,iban)
        VALUES(org,'Vzorčni izdajatelj','Vzorčna ulica 1','1000','Ljubljana','12345678','SI56191000000123438');
    INSERT INTO organizations(id,legal_name) VALUES(other_org,'Other company');
    INSERT INTO users(id,username,password_hash) VALUES
        (owner_id,'db-test-'||owner_id,'unused'),(viewer_id,'db-test-'||viewer_id,'unused');
    INSERT INTO memberships(user_id,organization_id,role) VALUES(owner_id,org,'OWNER'),(viewer_id,org,'VIEWER');
    INSERT INTO business_partners(id,organization_id,name,address,postal_code,city,country,kind,payment_days,discount,active)
        VALUES(customer,org,'Vzorčni kupec','Vzorčna ulica 2','1000','Ljubljana','SI','CUSTOMER',10,0,true);
    INSERT INTO invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
        VALUES(draft_a,org,customer,today,today,today+10,0,10.00,1),
              (draft_b,org,customer,today,today,today+10,0,10.00,1),
              (test_draft,org,customer,today,today,today+10,0,10.00,1);
    INSERT INTO invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
        SELECT org,d,0,'Vzorčna storitev','ura',1,10.00,0,10.00 FROM unnest(ARRAY[draft_a,draft_b,test_draft]) d;
    INSERT INTO test_invoice_sequences(organization_id,issue_year,last_number) VALUES(org,extract(year from today)::int,99);
    INSERT INTO test_invoice_issuances(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,snapshot)
        VALUES(org,test_draft,extract(year from today)::int,99,today,owner_id,1,'{}');

    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,owner_id,NULL);
        RAISE EXCEPTION 'Missing VAT attestation did not block booking';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'VAT attestation does not cover this invoice' THEN RAISE; END IF;
    END;
    INSERT INTO invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by)
        VALUES(org,'SI_SMALL_BUSINESS_EXEMPT',today,today,owner_id) RETURNING id INTO attestation;
    BEGIN
        PERFORM book_official_invoice(org,draft_a,2,owner_id,NULL);
        RAISE EXCEPTION 'Stale draft version did not block booking';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Draft version changed' THEN RAISE; END IF;
    END;
    BEGIN
        PERFORM book_official_invoice(other_org,draft_a,1,owner_id,NULL);
        RAISE EXCEPTION 'Cross-organization booking did not fail';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,viewer_id,NULL);
        RAISE EXCEPTION 'Non-owner booking did not fail';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        PERFORM book_official_invoice(org,test_draft,1,owner_id,NULL);
        RAISE EXCEPTION 'A TEST draft was reused for official booking';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Test-issued draft cannot be used for official issuance' THEN RAISE; END IF;
    END;
    UPDATE invoice_draft_lines SET amount=9.00 WHERE organization_id=org AND draft_id=draft_a;
    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,owner_id,NULL);
        RAISE EXCEPTION 'Inconsistent line amount did not block booking';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Draft party or line details are not ready' THEN RAISE; END IF;
    END;
    UPDATE invoice_draft_lines SET amount=10.00 WHERE organization_id=org AND draft_id=draft_a;
    IF EXISTS (SELECT 1 FROM official_invoice_sequences x WHERE x.organization_id=org) THEN
        RAISE EXCEPTION 'A rejected booking consumed an official number';
    END IF;

    preview := build_official_invoice_snapshot(org,draft_a,1,today);
    IF preview IS NULL OR preview ? 'number' OR EXISTS (
        SELECT 1 FROM official_invoice_sequences x WHERE x.organization_id=org
    ) OR EXISTS (
        SELECT 1 FROM official_invoices i WHERE i.organization_id=org
    ) THEN
        RAISE EXCEPTION 'Preview was empty, numbered or changed the ledger';
    END IF;
    review_a := official_invoice_review_fingerprint(org,draft_a,1,preview);
    review_b := official_invoice_review_fingerprint(org,draft_b,1,build_official_invoice_snapshot(org,draft_b,1,today));
    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,owner_id,NULL);
        RAISE EXCEPTION 'Booking did not require a matching review';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Invoice review changed' THEN RAISE; END IF;
    END;
    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,owner_id,review_b);
        RAISE EXCEPTION 'Used a matching review from another draft';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Invoice review changed' THEN RAISE; END IF;
    END;
    UPDATE business_partners SET name='Kupec po predogledu' WHERE organization_id=org AND id=customer;
    BEGIN
        PERFORM book_official_invoice(org,draft_a,1,owner_id,review_a);
        RAISE EXCEPTION 'Booking accepted a stale buyer review';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Invoice review changed' THEN RAISE; END IF;
    END;
    UPDATE business_partners SET name='Vzorčni kupec' WHERE organization_id=org AND id=customer;
    SELECT * INTO STRICT f FROM book_official_invoice(org,draft_a,1,owner_id,review_a);
    SELECT * INTO STRICT retried FROM book_official_invoice(org,draft_a,1,owner_id,review_a);
    SELECT * INTO STRICT s FROM book_official_invoice(org,draft_b,1,owner_id,review_b);
    IF f.sequence_number<>1 OR retried.sequence_number<>1 OR s.sequence_number<>2 THEN
        RAISE EXCEPTION 'Official numbers diverged from 1, same 1 on retry, then 2';
    END IF;
    IF (SELECT last_number FROM test_invoice_sequences WHERE organization_id=org)<>99 THEN
        RAISE EXCEPTION 'Official booking modified the TEST counter';
    END IF;
    UPDATE business_partners SET name='Spremenjeno po izdaji' WHERE organization_id=org AND id=customer;
    SELECT snapshot INTO STRICT document FROM official_invoices WHERE organization_id=org AND draft_id=draft_a;
    IF document IS DISTINCT FROM preview
        OR document #>> '{buyer,name}' IS DISTINCT FROM 'Vzorčni kupec'
        OR document #>> '{lines,0,description}' IS DISTINCT FROM 'Vzorčna storitev'
        OR document ->> 'vatAttestationId' IS DISTINCT FROM attestation::text THEN
        RAISE EXCEPTION 'Official invoice snapshot data changed or was incomplete';
    END IF;
    BEGIN
        UPDATE invoice_drafts SET notes='Forbidden' WHERE organization_id=org AND id=draft_a;
        RAISE EXCEPTION 'Booked draft remains editable';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE invoice_draft_lines SET description='Forbidden' WHERE organization_id=org AND draft_id=draft_a;
        RAISE EXCEPTION 'Booked draft line remains editable';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        DELETE FROM official_invoices WHERE organization_id=org AND draft_id=draft_a;
        RAISE EXCEPTION 'Official ledger is not immutable';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    RAISE NOTICE 'Official booking passed: permission, validation, retries, counter isolation and immutable snapshots';
END;
$$;
ROLLBACK;

-- Deliberate live HTTP rehearsals may already be present in this disposable database.
SELECT (not exists(select 1 from official_invoices where live_review_fingerprint is null)
    and not exists(select 1 from official_invoice_sequences s where not exists(
        select 1 from official_invoices i where i.organization_id=s.organization_id and i.issue_year=s.issue_year
    ))) AS no_persistent_fixtures;
