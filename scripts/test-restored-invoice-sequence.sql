-- Only for the disposable, named synthetic archive restored by CI.
BEGIN;
DO $test$
DECLARE
    original official_invoices%ROWTYPE;
    next_draft uuid:=gen_random_uuid();
    customer uuid;
    today date:=(clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    replay record;
    fresh record;
    preview jsonb;
BEGIN
    IF current_database()<>'mybiz_pdf_restored'
        OR (SELECT count(*) FROM organizations)<>1
        OR (SELECT count(*) FROM official_invoices)<>1
        OR (SELECT count(*) FROM booked_invoice_sample_pdfs)<>2 THEN
        RAISE EXCEPTION 'Expected the isolated synthetic restore';
    END IF;
    SELECT * INTO STRICT original FROM official_invoices;
    IF original.sequence_number<>1 OR original.issue_year<>extract(year FROM today)
        OR original.snapshot#>>'{seller,name}' IS DISTINCT FROM 'Zaklenjeni izdajatelj'
        OR original.snapshot#>>'{buyer,name}' IS DISTINCT FROM 'Zaklenjeni kupec Šumnik'
        OR NOT EXISTS (SELECT 1 FROM users WHERE id=original.issued_by AND username='synthetic-restore'
            AND password_hash='never-sign-in') THEN
        RAISE EXCEPTION 'Unexpected synthetic restore fixture';
    END IF;
    SELECT partner_id INTO STRICT customer FROM invoice_drafts
        WHERE organization_id=original.organization_id AND id=original.draft_id;
    UPDATE organizations SET legal_name='Izdajatelj po obnovi',address='Vzorčna ulica 1',postal_code='1000',
        city='Ljubljana',tax_number='12345678',iban='SI83000000000000097' WHERE id=original.organization_id;
    UPDATE business_partners SET name='Kupec po obnovi'
        WHERE organization_id=original.organization_id AND id=customer;

    SELECT * INTO STRICT replay FROM book_official_invoice(original.organization_id,original.draft_id,
        original.source_version,original.issued_by,
        official_invoice_review_fingerprint(original.organization_id,original.draft_id,
            original.source_version,original.snapshot));
    IF replay.sequence_number IS DISTINCT FROM original.sequence_number
        OR replay.issue_year IS DISTINCT FROM original.issue_year
        OR replay.issued_on IS DISTINCT FROM original.issued_on
        OR (SELECT snapshot FROM official_invoices WHERE organization_id=original.organization_id
            AND draft_id=original.draft_id) IS DISTINCT FROM original.snapshot
        OR (SELECT last_number FROM official_invoice_sequences WHERE organization_id=original.organization_id
            AND issue_year=original.issue_year) IS DISTINCT FROM original.sequence_number THEN
        RAISE EXCEPTION 'The restored review did not return the original unchanged';
    END IF;

    -- The fixture reserves attestation IDs by explicitly inserting them, so use an
    -- explicit newer ID inside the test transaction rather than advancing its identity sequence.
    INSERT INTO invoice_vat_attestations(id,organization_id,status,valid_from,valid_through,recorded_by)
        OVERRIDING SYSTEM VALUE VALUES (original.vat_attestation_id+1,original.organization_id,
            'SI_SMALL_BUSINESS_EXEMPT',today,today,original.issued_by);
    INSERT INTO invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
        VALUES(next_draft,original.organization_id,customer,today,today,today+10,0,9.50,1);
    INSERT INTO invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
        VALUES(original.organization_id,next_draft,0,'Vzorčna storitev po obnovi','ura',1,9.50,0,9.50);
    preview:=build_official_invoice_snapshot(original.organization_id,next_draft,1,today);
    SELECT * INTO STRICT fresh FROM book_official_invoice(original.organization_id,next_draft,1,
        original.issued_by,official_invoice_review_fingerprint(original.organization_id,next_draft,1,preview));
    IF fresh.issue_year IS DISTINCT FROM original.issue_year
        OR fresh.sequence_number IS DISTINCT FROM original.sequence_number+1
        OR (SELECT last_number FROM official_invoice_sequences WHERE organization_id=original.organization_id
            AND issue_year=original.issue_year) IS DISTINCT FROM fresh.sequence_number
        OR preview#>>'{buyer,name}' IS DISTINCT FROM 'Kupec po obnovi'
        OR preview#>>'{seller,name}' IS DISTINCT FROM 'Izdajatelj po obnovi' THEN
        RAISE EXCEPTION 'The next draft did not continue the restored numbering';
    END IF;
    RAISE NOTICE 'Restored synthetic invoice kept number and snapshot; a new synthetic draft used the next number';
END;
$test$;
ROLLBACK;
