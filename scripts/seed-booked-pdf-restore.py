"""Generate SQL for a designated, empty scratch DB from the JUnit synthetic PDF fixture."""
from base64 import b64decode, b64encode
from hashlib import sha256
import json
from pathlib import Path
import re
import sys

assert len(sys.argv) == 2
data = json.loads(Path(sys.argv[1]).read_text())
snap = data["snapshot"]
samples = data["samples"]
assert snap["seller"]["name"] == "Zaklenjeni izdajatelj" and snap["buyer"]["name"] == "Zaklenjeni kupec Šumnik"
assert snap["mode"] == "OFFICIAL" and snap["total"] == "10.00"
assert re.fullmatch(r"[a-f0-9]{64}", data["snapshotHash"])
assert [s["language"] for s in samples] == ["en","sl"]
for sample in samples:
    body = b64decode(sample["content"],validate=True)
    assert sha256(body).hexdigest() == sample["sha256"]
    assert re.fullmatch(r"SAMPLE-\d{4}-1-"+sample["language"]+r"[.]pdf",sample["filename"])
    assert body.startswith(b"%PDF-")
encoded = b64encode(json.dumps(data,ensure_ascii=False,separators=(",",":")).encode()).decode("ascii")
print(r"""\set ON_ERROR_STOP on
DO $guard$
BEGIN
 IF current_database() <> 'mybiz_pdf_rehearsal' OR EXISTS(SELECT 1 FROM public.organizations)
   THEN RAISE EXCEPTION 'A dedicated, empty PDF rehearsal database is required'; END IF;
END;
$guard$;
BEGIN;
CREATE TEMP TABLE pdf_restore_input(value jsonb NOT NULL);
""")
print(f"INSERT INTO pdf_restore_input VALUES(convert_from(decode('{encoded}','base64'),'UTF8')::jsonb);")
print(r"""
DO $test$
DECLARE
 data jsonb:=(SELECT value FROM pdf_restore_input);
 s jsonb:=data->'snapshot';
 a jsonb;
 org uuid:=gen_random_uuid();
 owner_id uuid:=gen_random_uuid();
 customer uuid:=gen_random_uuid();
 draft uuid:=gen_random_uuid();
 d date:=(s->>'issuedOn')::date;
 y integer:=extract(year from d)::int;
 vat bigint:=(s->>'vatAttestationId')::bigint;
 found_hash text;
BEGIN
 INSERT INTO organizations(id,legal_name) VALUES(org,s#>>'{seller,name}');
 INSERT INTO users(id,username,password_hash) VALUES(owner_id,'synthetic-restore','never-sign-in');
 INSERT INTO memberships(user_id,organization_id,role) VALUES(owner_id,org,'OWNER');
 INSERT INTO business_partners(id,organization_id,name,address,postal_code,city,country,kind,payment_days,discount,active)
 VALUES(customer,org,s#>>'{buyer,name}',s#>>'{buyer,address}',s#>>'{buyer,postalCode}',s#>>'{buyer,city}','SI','CUSTOMER',10,0,true);
 INSERT INTO invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
 VALUES(draft,org,customer,d,(s->>'serviceDate')::date,(s->>'dueDate')::date,0,10,1);
 INSERT INTO invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
 VALUES(org,draft,0,s#>>'{lines,0,description}',s#>>'{lines,0,unit}',1,10,0,10);
 INSERT INTO invoice_vat_attestations(id,organization_id,status,valid_from,valid_through,recorded_by) OVERRIDING SYSTEM VALUE
 VALUES(vat,org,'SI_SMALL_BUSINESS_EXEMPT',(s->>'serviceDate')::date,d,owner_id);
 INSERT INTO official_invoice_sequences(organization_id,issue_year,last_number) VALUES(org,y,1);
 INSERT INTO official_invoices(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,vat_attestation_id,snapshot)
 VALUES(org,draft,y,1,d,owner_id,1,vat,s);
 FOR a IN SELECT value FROM jsonb_array_elements(data->'samples') LOOP
   found_hash := store_booked_sample_pdf(org,draft,owner_id,a->>'language',a->>'filename',
       data->>'snapshotHash',decode(a->>'content','base64'));
   IF found_hash IS DISTINCT FROM a->>'sha256' THEN RAISE EXCEPTION 'Generated synthetic bytes did not match'; END IF;
 END LOOP;
END;
$test$;
COMMIT;
""")
