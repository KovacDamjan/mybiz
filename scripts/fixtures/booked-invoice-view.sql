-- Disposable CI on the TEST-issuance-disabled job only, after normal acceptance.
\set ON_ERROR_STOP on
BEGIN;
SELECT set_config('mybiz.booked_view_fixture_owner', :'viewer_owner', true);
DO $fixture$
DECLARE
    base_org uuid;
    owner_id uuid;
    buyer_id constant uuid := 'b0000000-0000-4000-8000-000000000001';
    draft_id constant uuid := 'b0000000-0000-4000-8000-000000000002';
    today date := (clock_timestamp() AT TIME ZONE 'Europe/Ljubljana')::date;
    review text;
BEGIN
    IF current_database() <> 'mybiz' OR EXISTS(SELECT 1 FROM official_invoices)
        OR EXISTS(SELECT 1 FROM official_invoice_sequences) THEN
        RAISE EXCEPTION 'A disposable unbooked CI database is required';
    END IF;
    SELECT m.organization_id,u.id INTO STRICT base_org,owner_id
        FROM users u JOIN memberships m ON m.user_id=u.id
        WHERE u.username=current_setting('mybiz.booked_view_fixture_owner')
          AND u.enabled AND m.role='OWNER';
    UPDATE organizations SET legal_name='Sample frozen seller',address='Vzorčna ulica 1',
        postal_code='1000',city='Ljubljana',tax_number='12345678',iban='SI56191000000123438' WHERE id=base_org;
    INSERT INTO business_partners(id,organization_id,name,address,postal_code,city,country,kind,payment_days,discount,active)
        VALUES(buyer_id,base_org,'Sample frozen buyer','Vzorčna ulica 2','1000','Ljubljana','SI','CUSTOMER',10,0,true);
    INSERT INTO invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version,notes)
        VALUES(draft_id,base_org,buyer_id,today,today,today+10,25,1.55,1,'Sample immutable note');
    INSERT INTO invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
        VALUES(base_org,draft_id,0,'Sample service <b>literal</b>','ura',2.5,0.9156,10,2.06);
    INSERT INTO invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by)
        VALUES(base_org,'SI_SMALL_BUSINESS_EXEMPT',today,today,owner_id);
    review:=official_invoice_review_fingerprint(base_org,draft_id,1,
        build_official_invoice_snapshot(base_org,draft_id,1,today));
    PERFORM book_official_invoice(base_org,draft_id,1,owner_id,review);
    UPDATE business_partners SET name='Sample edited buyer' WHERE organization_id=base_org AND id=buyer_id;
    UPDATE organizations SET legal_name='Sample edited seller' WHERE id=base_org;
END;
$fixture$;
COMMIT;
