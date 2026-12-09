"""Authenticated invoice smoke test. Use only a disposable database."""
from concurrent.futures import ThreadPoolExecutor
import http.cookiejar
from calendar import monthrange
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import json
import os
import shutil
import subprocess
import urllib.error
import urllib.parse
import urllib.request
import uuid

base = os.environ.get("MYBIZ_TEST_URL", "http://127.0.0.1:8088")
http = urllib.request.build_opener(
    urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
)


def req(path, expected=200, method="GET", body=None, csrf=False, form=False, csv_body=False, extra_headers=None,
        expected_error_headers=None):
    headers = dict(extra_headers or {})
    if csrf:
        token = req("/api/v1/auth/csrf")
        headers[token["headerName"]] = token["token"]
    if body is not None:
        if csv_body:
            headers["Content-Type"] = "text/csv"
        elif form:
            body = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            body = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
    request = urllib.request.Request(base + path, body, headers, method=method)
    try:
        with http.open(request, timeout=10) as response:
            status, data = response.status, response.read()
            if "/official-preview?" in path and status == 200:
                assert "no-store" in response.headers["Cache-Control"]
            if response.headers.get_content_type() == "text/csv":
                assert status == expected and "no-store" in response.headers["Cache-Control"]
                assert response.headers["Content-Disposition"].startswith("attachment;")
                return data
            if response.headers.get_content_type() == "application/pdf":
                assert status == expected
                assert data.startswith(b"%PDF-")
                expected_disposition = "inline;" if "/quotes/" in path and "download=true" not in path else "attachment;"
                assert response.headers["Content-Disposition"].startswith(expected_disposition)
                assert "no-store" in response.headers["Cache-Control"]
                return data
    except urllib.error.HTTPError as error:
        status, data = error.code, error.read()
        if expected_error_headers:
            assert not data, (path, status)
            for name, value in expected_error_headers.items():
                assert error.headers.get(name) == value, (path, name, error.headers.get(name))
    assert status in (expected if isinstance(expected, tuple) else (expected,)), (method, path, status, expected, data[:200])
    return json.loads(data) if status == 200 and data else None


req("/api/v1/auth/me", 401)
req("/api/v1/auth/login", 204, "POST", {
    "username": os.environ["MYBIZ_OWNER_USERNAME"],
    "password": os.environ["MYBIZ_OWNER_PASSWORD"],
}, csrf=True, form=True)
org = req("/api/v1/auth/me")["organizations"][0]["id"]
api = "/api/v1/organizations/" + org
partner_id, unit_id, product_id, draft_id, other_org = [str(uuid.uuid4()) for _ in range(5)]
req(api + "/partners/" + partner_id, 200, "PUT", {
    "name": "Test Customer", "country": "SI", "kind": "CUSTOMER",
    "paymentDays": 10, "discount": "0", "active": True,
}, csrf=True)
req(api + "/units/" + unit_id, 200, "PUT", {
    "name": "Test hour " + unit_id[:8], "symbol": unit_id[:8], "active": True,
}, csrf=True)
product = {
    "code": product_id[:8], "name": "Test product", "unitId": unit_id,
    "price": "0.9156", "discount": "10", "active": True,
}
req(api + "/products/" + product_id, 200, "PUT", product, csrf=True)
drafts = api + "/invoice-drafts"
path = drafts + "/" + draft_id
draft = {
    "version": 0, "partnerId": partner_id, "invoiceDate": "2027-01-03",
    "dueDate": "2027-01-13", "notes": "Synthetic smoke data",
    "documentDiscount": "25",
    "lines": [
        {"productId": product_id, "description": "First line", "unit": "h",
         "quantity": "2.5", "price": "0.9156", "discount": "10"},
        {"description": "Manual\nsecond line", "unit": "kos",
         "quantity": "1", "price": "0.005", "discount": "0"},
    ],
}
req(path, 403, "PUT", draft)
saved = req(path, 200, "PUT", draft, csrf=True)
assert saved["version"] == 1 and saved["total"] == "1.55", saved
assert [x["amount"] for x in saved["lines"]] == ["2.06", "0.01"]
assert any(x["id"] == draft_id for x in req(drafts))
product["price"] = "20"
req(api + "/products/" + product_id, 200, "PUT", product, csrf=True)
assert req(path)["lines"][0]["price"] == "0.9156"
edited = {**draft, "version": 1, "lines": list(reversed(draft["lines"]))}
saved = req(path, 200, "PUT", edited, csrf=True)
assert saved["version"] == 2 and saved["lines"][0]["description"] == "Manual\nsecond line"
req(path, 409, "PUT", edited, csrf=True)
req(path, 400, "PUT", {**edited, "version": 2, "partnerId": str(uuid.uuid4())}, csrf=True)
req("/api/v1/organizations/" + other_org + "/invoice-drafts/" + draft_id, 403)
assert req(path)["version"] == 2
draft_pdf=path+"/draft-pdf?version=2"
req(path+"/draft-pdf?version=0",400)
req(path+"/draft-pdf?version=2&locale=xx",400)
req(path+"/draft-pdf?version=1",409)
req(f"/api/v1/organizations/{other_org}/invoice-drafts/{draft_id}/draft-pdf?version=2",403)
for locale,title,warning,amount in [("sl","OSNUTEK RAČUNA","Ni veljaven račun","1,55 EUR"),
                                    ("en","INVOICE DRAFT","Not a valid invoice","1.55 EUR")]:
    draft_pdf_bytes=req(draft_pdf+"&locale="+locale)
    if shutil.which("pdftotext"):
        extracted=subprocess.check_output(["pdftotext","-","-"],input=draft_pdf_bytes).decode()
        assert all(v in extracted for v in (title,warning,amount,"Test Customer","First line")), extracted
        assert "TEST-" not in extracted and "IBAN:" not in extracted, extracted
assert req(path)["version"]==2
req(path+"/test-issuance",404)
print("Standalone PDF works on incomplete saved drafts without issuance, in both languages")
print("Invoice draft smoke passed: CSRF, create, preview totals, catalog independence, reorder, stale write, tenant access")

# Verify exact, ordered price history, independent of immutable draft lines and across pages.
history_path=api+"/products/"+product_id+"/price-history"
initial_prices=req(history_path)
assert [row["price"] for row in initial_prices["rows"]]==["20.0000","0.9156"]
assert initial_prices["nextBefore"] is None
req(history_path+"?before="+str(uuid.uuid4()),404)
req(f"/api/v1/organizations/{other_org}/products/{product_id}/price-history",403)
req(api+"/products/"+str(uuid.uuid4())+"/price-history",404)
history_id=str(uuid.uuid4())
history_product={**product,"code":"PRICE-HISTORY-"+history_id[:8],"name":"Synthetic price history","active":False}
for digit in range(22):
    req(api+"/products/"+history_id,200,"PUT",
        {**history_product,"price":f"999999999999.{digit:04d}","discount":"1.23"},csrf=True)
history_url=api+"/products/"+history_id+"/price-history"
history_first=req(history_url)
assert len(history_first["rows"])==20 and history_first["nextBefore"]==history_first["rows"][-1]["id"]
history_second=req(history_url+"?before="+history_first["nextBefore"])
assert [row["price"] for row in history_second["rows"]]==["999999999999.0001","999999999999.0000"]
req(history_url+"?before="+initial_prices["rows"][0]["id"],404)
req(api+"/products/"+history_id,200,"PUT",{**history_product,"price":"999999999999.0021","discount":"9.99"},csrf=True)
assert req(history_url)==history_first
assert req(path)["version"]==2
assert req(path)["lines"][1]["price"]=="0.9156"
print("Catalog price history passed: exact values, scope, stable cursor, no price entry for discount-only edits and frozen invoice lines")


# Quotes remain separate from invoices until the caller explicitly converts a current saved version.
quote_date = datetime.now(ZoneInfo("Europe/Ljubljana")).date()
quotes = api + "/quotes"
quote_id = str(uuid.uuid4())
quote_path = quotes + "/" + quote_id
quote = {**draft, "invoiceDate": quote_date.isoformat(), "dueDate": (quote_date + timedelta(days=30)).isoformat()}
req(quote_path, 403, "PUT", quote)
req(quote_path, 400, "PUT", {**quote, "dueDate": (quote_date-timedelta(days=1)).isoformat()}, csrf=True)
req(quote_path, 422, "PUT", {**quote, "partnerId": str(uuid.uuid4())}, csrf=True)
q = req(quote_path, 200, "PUT", quote, csrf=True)
assert q["total"] == "1.55" and q["version"] == 1 and not q["converted_draft_id"]
assert any(row["id"] == quote_id for row in req(quotes))
req(drafts + "/" + quote_id, 404)
req(f"/api/v1/organizations/{other_org}/quotes/{quote_id}", 403)
req(quote_path + "/convert", 403, "POST", {"version": 1})
req(f"/api/v1/organizations/{other_org}/quotes/{quote_id}/convert", 403, "POST", {"version": 1}, csrf=True)
quote_changed = {**quote, "version": 1, "lines": list(reversed(quote["lines"]))}
changed_quote = req(quote_path, 200, "PUT", quote_changed, csrf=True)
assert changed_quote["version"] == 2 and changed_quote["lines"][0]["description"] == "Manual\nsecond line"
req(quote_path, 409, "PUT", quote_changed, csrf=True)
pdf_path = quote_path + "/pdf?version=2"
sl_quote_pdf = req(pdf_path + "&locale=sl")
assert req(pdf_path + "&locale=en&download=true") != sl_quote_pdf
req(quote_path + "/pdf?version=1", 409)
req(pdf_path + "&locale=unsupported", 400)
req(quotes + "/" + str(uuid.uuid4()) + "/pdf?version=1", 404)
req(f"/api/v1/organizations/{other_org}/quotes/{quote_id}/pdf?version=2", 403)
assert changed_quote["buyer_name"] == "Test Customer"
buyer_profile = {"country":"SI","kind":"CUSTOMER","paymentDays":10,"discount":"0","active":True}
req(api + "/partners/" + partner_id, 200, "PUT", {**buyer_profile,"name":"Changed quote customer"}, csrf=True)
assert req(quote_path)["buyer_name"] == "Test Customer"
assert next(row for row in req(quotes) if row["id"] == quote_id)["partner_name"] == "Test Customer"
old_company=req(api)
company_keys={"legalName":"legal_name","address":"address","postalCode":"postal_code","city":"city",
              "taxNumber":"tax_number","registrationNumber":"registration_number","iban":"iban"}
restore_company={field:old_company[column] for field,column in company_keys.items()}
def company_tag():
    with http.open(base+api,timeout=10) as response:
        assert "no-store" in response.headers["Cache-Control"]
        tag=response.headers["ETag"]
        assert len(tag)==66 and tag[0]==tag[-1]=='"'
        return tag
prior_tag=company_tag()
req(api, 200, "PUT", {**restore_company,"legalName":"Changed quote supplier"}, csrf=True, extra_headers={"If-Match":prior_tag})
current_tag=company_tag()
assert prior_tag!=current_tag
req(api, 412, "PUT", restore_company, csrf=True, extra_headers={"If-Match":prior_tag})
assert req(api)["legal_name"]=="Changed quote supplier"
req(api, 400, "PUT", restore_company, csrf=True, extra_headers={"If-Match":"*"})
req(f"/api/v1/organizations/{other_org}",403,"PUT",restore_company,csrf=True,extra_headers={"If-Match":current_tag})
new_quote_pdf = req(pdf_path)
if shutil.which("pdftotext"):
    def pdf_text(blob):
        return subprocess.check_output(["pdftotext", "-", "-"], input=blob).decode()
    assert "Test Customer" in pdf_text(sl_quote_pdf) and old_company["legal_name"] in pdf_text(sl_quote_pdf)
    assert "1,55 EUR" in pdf_text(sl_quote_pdf)
    assert pdf_text(new_quote_pdf) == pdf_text(sl_quote_pdf)
req(api + "/partners/" + partner_id, 200, "PUT", {**buyer_profile,"name":"Test Customer"}, csrf=True)
req(api, 200, "PUT", restore_company, csrf=True)
print("Quote PDF passed: inline/download, locale, saved version, tenant scope and frozen buyer and seller")
req(quote_path + "/convert", 409, "POST", {"version": 1}, csrf=True)
req(quote_path + "/convert", 400, "POST", {"version": 0}, csrf=True)
for dates in [
    {"invoiceDate": (quote_date-timedelta(days=2)).isoformat(), "dueDate": (quote_date-timedelta(days=1)).isoformat()},
    {"invoiceDate": (quote_date+timedelta(days=1)).isoformat(), "dueDate": (quote_date+timedelta(days=2)).isoformat()},
    {"documentDiscount": "100"},
]:
    invalid = quotes + "/" + str(uuid.uuid4())
    req(invalid, 200, "PUT", {**quote, **dates}, csrf=True)
    req(invalid + "/convert", 422, "POST", {"version": 1}, csrf=True)
    assert req(invalid)["converted_draft_id"] is None
def convert_quote(_):
    return req(quote_path + "/convert", 200, "POST", {"version": 2}, csrf=True)["draft_id"]
with ThreadPoolExecutor(max_workers=5) as pool:
    draft_ids = list(pool.map(convert_quote, range(8)))
assert len(set(draft_ids)) == 1 and draft_ids[0] != quote_id
quote_invoice_path = drafts + "/" + draft_ids[0]
result = req(quote_invoice_path)
assert result["total"] == changed_quote["total"] and result["lines"] == changed_quote["lines"]
assert result["invoice_date"] == quote_date.isoformat()
assert result["due_date"] == (quote_date + timedelta(days=10)).isoformat()
assert not result["service_date"] and not result["test_issuance"]
assert req(quote_path)["converted_draft_id"] == draft_ids[0]
req(quote_path, 409, "PUT", {**quote_changed, "version": 2}, csrf=True)
req(quote_invoice_path, 200, "PUT", {**quote_changed, "version": 1, "invoiceDate": result["invoice_date"],
    "dueDate": result["due_date"], "notes": "Changed only in invoice draft",
    "lines": [{**quote_changed["lines"][0], "description": "Changed line"}, quote_changed["lines"][1]]}, csrf=True)
assert req(quote_path)["lines"] == changed_quote["lines"]
print("Quote smoke passed: exact totals, versions, tenant scope, valid dates, concurrent idempotent conversion and independence")

# Monthly contract: one editable invoice draft for each elapsed period, without issuance.
contracts = api + "/recurring-contracts"
contract_id = str(uuid.uuid4())
contract_path = contracts + "/" + contract_id
prior_month_end = quote_date.replace(day=1) - timedelta(days=1)
rec_start = prior_month_end.replace(day=min(quote_date.day, prior_month_end.day))
period_two = quote_date.replace(day=min(quote_date.day, rec_start.day))
contract = {**draft, "version":0, "title":"Vzorec vzdrževanja", "invoiceDate":rec_start.isoformat(),
            "dueDate":quote_date.isoformat(), "intervalMonths":1, "active":False}
req(contract_path,403,"PUT",contract)
req(contract_path,400,"PUT",{**contract,"intervalMonths":2},csrf=True)
req(contract_path,400,"PUT",{**contract,"dueDate":(rec_start-timedelta(days=1)).isoformat()},csrf=True)
req(contract_path,400,"PUT",{**contract,"documentDiscount":"100"},csrf=True)
first_contract = req(contract_path,200,"PUT",contract,csrf=True)
assert first_contract["next_due_on"] == rec_start.isoformat() and first_contract["total"] == "1.55"
assert req(contract_path+"/generate",200,"POST",{"version":1},csrf=True)["outcome"] == "PAUSED"
activated = {**contract,"version":1,"active":True}
assert req(contract_path,200,"PUT",activated,csrf=True)["version"] == 2
assert any(row["id"] == contract_id for row in req(contracts))
req(contract_path+"/generate",409,"POST",{"version":1},csrf=True)
req(contract_path+"/generate",403,"POST",{"version":2})
req(f"/api/v1/organizations/{other_org}/recurring-contracts/{contract_id}/generate",403,"POST",{"version":2},csrf=True)
def generate_recurring(_):
    return req(contract_path+"/generate",200,"POST",{"version":2},csrf=True)
with ThreadPoolExecutor(max_workers=5) as pool:
    outputs=list(pool.map(generate_recurring,range(8)))
created=[run for result in outputs for run in result["created"]]
assert sorted(run["periodOn"] for run in created) == [rec_start.isoformat(),period_two.isoformat()]
assert len({run["draftId"] for run in created}) == 2 and all(r["templateVersion"] == 2 for r in created)
history=req(contract_path+"/runs")
assert sorted(row["draftId"] for row in history) == sorted(row["draftId"] for row in created)
assert req(contract_path+"/generate",200,"POST",{"version":2},csrf=True)["outcome"] == "ENDED"
for run in history:
    generated=req(drafts+"/"+run["draftId"])
    assert generated["invoice_date"] == quote_date.isoformat() and not generated["service_date"]
    assert generated["due_date"] == (quote_date+timedelta(days=10)).isoformat()
    assert generated["total"] == first_contract["total"] and generated["lines"] == first_contract["lines"]
    assert not generated["test_issuance"]
req(contract_path,409,"PUT",{**activated,"version":2,"intervalMonths":3},csrf=True)
req(contract_path,409,"PUT",{**activated,"version":2,"invoiceDate":(rec_start-timedelta(days=1)).isoformat()},csrf=True)
req(contract_path,409,"PUT",activated,csrf=True)
assert req(contract_path,200,"PUT",{**activated,"version":2,"notes":"Nova predloga","lines":list(reversed(draft["lines"]))},csrf=True)["version"] == 3
assert req(drafts+"/"+history[0]["draftId"])["lines"] == first_contract["lines"]
future_contract_path=contracts+"/"+str(uuid.uuid4())
future=(quote_date+timedelta(days=1)).isoformat()
req(future_contract_path,200,"PUT",{**contract,"invoiceDate":future,"dueDate":None,"active":True},csrf=True)
assert req(future_contract_path+"/generate",200,"POST",{"version":1},csrf=True)["outcome"] == "NOT_DUE"
catchup_path=contracts+"/"+str(uuid.uuid4())
old_start=quote_date.replace(year=quote_date.year-1,day=min(quote_date.day,monthrange(quote_date.year-1,quote_date.month)[1]))
req(catchup_path,200,"PUT",{**contract,"invoiceDate":old_start.isoformat(),"active":True},csrf=True)
initial_catchup=req(catchup_path+"/generate",200,"POST",{"version":1},csrf=True)
assert len(initial_catchup["created"]) == 12 and initial_catchup["remainingDue"]
resumed=req(catchup_path+"/generate",200,"POST",{"version":1},csrf=True)
assert len(resumed["created"]) == 1 and not resumed["remainingDue"]
assert len({r["periodOn"] for r in req(catchup_path+"/runs")}) == 13
print("Recurring contract passed: pause, inclusive end, version guards, concurrent idempotency, resumable catch-up and draft-only output")

vat_path = api + "/invoice-settings/vat-status"
vat = req(vat_path)
if vat["status"] != "UNCONFIRMED":
    vat = req(vat_path, 200, "PUT", {"expectedRevision": vat["revision"], "status": "UNCONFIRMED"}, csrf=True)
req(vat_path, 403, "PUT", {"expectedRevision": vat["revision"], "status": "UNCONFIRMED"})
req(f"/api/v1/organizations/{other_org}/invoice-settings/vat-status", 403)

# A read-only readiness check never allocates a number or enables production issuance.
pre_path = drafts + "/" + str(uuid.uuid4())
today = datetime.now(ZoneInfo("Europe/Ljubljana")).date()
pre = {**draft, "invoiceDate": today.isoformat(), "dueDate": (today + timedelta(days=10)).isoformat()}
req(pre_path, 200, "PUT", pre, csrf=True)
preflight = req(pre_path + "/issue-readiness")
assert "SERVICE_DATE" in preflight["errors"] and not preflight["liveIssuanceEnabled"]
req(pre_path, 400, "PUT", {**pre, "version": 1, "serviceDate": (today + timedelta(days=1)).isoformat()}, csrf=True)
req(api, 200, "PUT", {"legalName": "CI Test Organization", "address": "Vzorčna ulica 1",
    "postalCode": "1000", "city": "Ljubljana", "taxNumber": "12345678", "iban": "SI56191000000123438"}, csrf=True)
req(api + "/partners/" + partner_id, 200, "PUT", {
    "name": "Test Customer", "address": "Vzorčna ulica 2", "postalCode": "1000", "city": "Ljubljana",
    "country": "SI", "kind": "CUSTOMER", "paymentDays": 10, "discount": "0", "active": True,
}, csrf=True)
patched = req(pre_path, 200, "PUT", {**pre, "version": 1, "serviceDate": today.isoformat()}, csrf=True)
assert patched["service_date"] == today.isoformat()
preflight = req(pre_path + "/issue-readiness")
assert preflight["dataComplete"] and not preflight["liveIssuanceEnabled"]
assert "VAT_STATUS_UNVERIFIED" in preflight["activationBlocks"]
req(pre_path + "/official-preview?version=2", 409)
assert not req(pre_path)["test_issuance"]
attestation = {"expectedRevision": vat["revision"], "status": "SI_SMALL_BUSINESS_EXEMPT",
               "validFrom": today.isoformat(), "validThrough": today.isoformat(), "attested": True}
req(vat_path, 400, "PUT", {**attestation, "attested": False}, csrf=True)
req(vat_path, 400, "PUT", {**attestation, "validThrough": (today-timedelta(days=1)).isoformat()}, csrf=True)
later = (today+timedelta(days=1)).isoformat()
future = req(vat_path, 200, "PUT", {**attestation, "validFrom": later, "validThrough": later}, csrf=True)
assert "VAT_STATUS_OUTSIDE_PERIOD" in req(pre_path + "/issue-readiness")["activationBlocks"]
req(vat_path, 409, "PUT", attestation, csrf=True)
confirmed = req(vat_path, 200, "PUT", {**attestation, "expectedRevision": future["revision"]}, csrf=True)
assert confirmed["status"] == "SI_SMALL_BUSINESS_EXEMPT"
assert confirmed["validFrom"] == today.isoformat() and confirmed["recordedAt"]
checked = req(pre_path + "/issue-readiness")
assert checked["dataComplete"] and not checked["liveIssuanceEnabled"] and checked["activationBlocks"] == ["LIVE_ISSUANCE_DISABLED"]
cfg = req(drafts + "/capabilities")
rehearsal_path = pre_path + "/official-preview/rehearsal"
review_pdf_path = pre_path + "/official-preview/sample-pdf"
preview_path = pre_path + "/official-preview?version=2"
peek = req(preview_path)
assert len(peek["reviewFingerprint"]) == 64
assert peek["mode"] == "PREVIEW" and "number" not in peek and "issuedBy" not in peek
assert peek["seller"]["iban"] == "SI56191000000123438" and peek["buyer"]["name"] == "Test Customer"
assert peek["dueDate"] == pre["dueDate"] and peek["serviceDate"] == today.isoformat()
assert peek["total"] == patched["total"] and [line["amount"] for line in peek["lines"]] == ["2.06", "0.01"]
confirmation = {"version": patched["version"], "reviewFingerprint": peek["reviewFingerprint"], "acknowledged": True}
pdf_review = {k:confirmation[k] for k in ("version","reviewFingerprint")}
if cfg["testIssuance"]:
    req(review_pdf_path, 403, "POST", pdf_review)
    req(review_pdf_path + "?locale=xx", 400, "POST", pdf_review, csrf=True)
    req(f"/api/v1/organizations/{other_org}/invoice-drafts/{pre_path.split('/')[-1]}/official-preview/sample-pdf",
        403, "POST", pdf_review, csrf=True)
    for locale,heading,notice,amount in [("sl","PREDOGLED RAČUNA","Ni veljaven račun",peek["total"].replace(".",",")+" EUR"),
                                         ("en","INVOICE PREVIEW","Not a valid invoice",peek["total"]+" EUR")]:
        review_sample=req(review_pdf_path+"?locale="+locale,200,"POST",pdf_review,csrf=True)
        if shutil.which("pdftotext"):
            extracted=subprocess.check_output(["pdftotext","-","-"],input=review_sample).decode()
            assert all(name in extracted for name in (heading,notice,amount,peek["seller"]["name"],peek["buyer"]["name"]))
            assert "SAMPLE-" not in extracted and "TEST-" not in extracted
    req(rehearsal_path, 403, "POST", confirmation)
    req(rehearsal_path, 400, "POST", {**confirmation, "acknowledged": False}, csrf=True)
    req(rehearsal_path, 400, "POST", {**confirmation, "acknowledged": None}, csrf=True)
    req(rehearsal_path, 400, "POST", {**confirmation, "reviewFingerprint": "not-a-fingerprint"}, csrf=True)
    req(rehearsal_path, 409, "POST", {**confirmation, "reviewFingerprint": "0"*64}, csrf=True)
    req(rehearsal_path, 409, "POST", {**confirmation, "version": 1}, csrf=True)
    req(f"/api/v1/organizations/{other_org}/invoice-drafts/{pre_path.split('/')[-1]}/official-preview/rehearsal",
        403, "POST", confirmation, csrf=True)
    seller = {"legalName": "CI Test Organization", "address": "Vzorčna ulica 1",
              "postalCode": "1000", "city": "Ljubljana", "taxNumber": "12345678", "iban": "SI56191000000123438"}
    req(api, 200, "PUT", {**seller, "address": "Spremenjeni naslov 1"}, csrf=True)
    req(rehearsal_path, 409, "POST", confirmation, csrf=True)
    req(review_pdf_path, 409, "POST", pdf_review, csrf=True)
    assert req(preview_path)["reviewFingerprint"] != peek["reviewFingerprint"]
    req(api, 200, "PUT", seller, csrf=True)
    for _ in range(2):
        assert req(rehearsal_path, 200, "POST", confirmation, csrf=True) == {
            "mode": "REHEARSAL", "confirmed": True, "issued": False}
    print("Explicit confirmation rehearsal passed: acknowledgment, owner scope, live data change and repeat safety")
else:
    req(review_pdf_path, 404, "POST", pdf_review, csrf=True)
    req(rehearsal_path, 404, "POST", confirmation, csrf=True)
    print("Confirmation rehearsal is disabled")
credits = api + "/credit-note-drafts"
assert req(credits + "/capabilities")["testSources"] == cfg["testIssuance"]
assert req(credits + "/sources") == [] and req(credits) == []
req(credits + "/sources/" + pre_path.rsplit("/", 1)[-1], 404)
credit_test_source = None
if cfg["testIssuance"]:
    credit_test_source = str(uuid.uuid4())
    credit_test_draft = drafts + "/" + credit_test_source
    req(credit_test_draft, 200, "PUT", pre, csrf=True)
    req(credit_test_draft + "/issue-test", 200, "POST", {"version": 1}, csrf=True)
    original_credit_snapshot = req(credit_test_draft + "/test-issuance")
    source = req(credits + "/sources/" + credit_test_source + "?mode=TEST")
    assert source["invoice"]["reference"] == original_credit_snapshot["number"]
    assert source["invoice"]["buyer"] == "Test Customer"
    assert [l["maximum"] for l in source["lines"]] == ["1.55", "0.00"]
    assert any(item["id"] == credit_test_source for item in req(credits + "/sources?mode=TEST"))
    req(credits + "/sources/" + credit_test_source, 404)  # No TEST to official promotion.
    correction_id = str(uuid.uuid4())
    correction_path = credits + "/" + correction_id
    note = {"version":0,"mode":"TEST","sourceId":credit_test_source,"reason":"Del storitve odpovedan",
            "lines":[{"position":0,"quantity":"1.2500"}]}
    req(correction_path, 403, "PUT", note)
    req(f"/api/v1/organizations/{other_org}/credit-note-drafts/{correction_id}", 403, "PUT", note, csrf=True)
    req(correction_path, 404, "PUT", {**note,"mode":"OFFICIAL"}, csrf=True)
    for invalid in [
        {"reason":" "}, {"lines":[{"position":0,"quantity":"2.5001"}]},
        {"lines":[{"position":0,"quantity":"0"}]}, {"lines":[{"position":1,"quantity":"1"}]},
        {"lines":[{"position":0,"quantity":"1"},{"position":0,"quantity":"0.5"}]},
        {"lines":[{"position":1000,"quantity":"1"}]},
    ]:
        req(correction_path, 400, "PUT", {**note,**invalid}, csrf=True)
    partial = req(correction_path,200,"PUT",note,csrf=True)
    assert partial["creditTotal"] == "0.78" and partial["version"] == 1
    full = {**note,"version":1,"lines":[{"position":0,"quantity":"2.5"},{"position":1,"quantity":"1"}]}
    saved_credit = req(correction_path,200,"PUT",full,csrf=True)
    assert saved_credit["creditTotal"] == "1.55" and saved_credit["version"] == 2
    req(correction_path,409,"PUT",full,csrf=True)
    req(correction_path,409,"PUT",{**full,"version":2,"sourceId":str(uuid.uuid4())},csrf=True)
    assert req(correction_path) == saved_credit
    assert req(credits + "?mode=TEST")[0]["id"] == correction_id and req(credits) == []
    halves = [str(uuid.uuid4()),str(uuid.uuid4())]
    for index,half in enumerate(halves,1):
        assert req(credits + "/" + half,200,"PUT",{**note,"reason":f"Batch sample half {index}"},csrf=True)["creditTotal"] == "0.78"
    source_root = credits + "/sources/" + credit_test_source
    page = req(source_root + "/drafts?mode=TEST")
    assert not page["hasNext"] and {row["id"] for row in page["rows"]} == {correction_id,*halves}
    assert req(source_root + "/drafts?mode=TEST&page=1") == {"rows":[],"hasNext":False}
    batch = {"mode":"TEST","drafts":[{"id":half,"version":1} for half in halves]}
    batch_url = source_root + "/batch-preview"
    req(batch_url,403,"POST",batch)
    req(batch_url,404,"POST",{**batch,"mode":"OFFICIAL"},csrf=True)
    req(f"/api/v1/organizations/{other_org}/credit-note-drafts/sources/{credit_test_source}/batch-preview",403,"POST",batch,csrf=True)
    req(batch_url,404,"POST",{**batch,"drafts":[{"id":str(uuid.uuid4()),"version":1}]},csrf=True)
    req(batch_url,409,"POST",{**batch,"drafts":[{"id":correction_id,"version":1}]},csrf=True)
    req(batch_url,400,"POST",{**batch,"drafts":[batch["drafts"][0]]*2},csrf=True)
    checked = req(batch_url,200,"POST",batch,csrf=True)
    assert checked["result"] == "WITHIN_LIMIT" and checked["total"] == "1.55" and checked["remaining"] == "0.00"
    assert checked["credits"] == [{"id":halves[0],"amount":"0.78"},{"id":halves[1],"amount":"0.77"}]
    assert req(batch_url,200,"POST",batch,csrf=True) == checked
    capped = req(batch_url,200,"POST",{**batch,"drafts":batch["drafts"]+[{"id":correction_id,"version":2}]},csrf=True)
    assert capped["result"] == "OVER_QUANTITY" and capped["rejectedDraft"] == correction_id
    assert capped["sourcePosition"] == 0 and not capped["credits"] and capped["total"] is None
    assert req(correction_path) == saved_credit
    assert req(credit_test_draft + "/test-issuance") == original_credit_snapshot
    print("Credit draft and combined review passed: exact cumulative cents, no posting, frozen drafts, limits, retries, CSRF and scope")
else:
    req(credits + "/sources?mode=TEST",404)
    req(credits + "?mode=TEST",404)
    source_root = credits + "/sources/" + pre_path.rsplit("/",1)[-1]
    req(source_root+"/drafts?mode=TEST",404)
    req(source_root+"/batch-preview",404,"POST",{"mode":"TEST","drafts":[{"id":str(uuid.uuid4()),"version":1}]},csrf=True)
    print("TEST credit mode is disabled")
finance = api + "/finance"
assert req(finance + "/capabilities")["testSources"] == cfg["testIssuance"]
assert req(finance + "/receivables") == [] and req(finance + "/receipts") == []
finance_browser_source = None
if cfg["testIssuance"]:
    assert credit_test_source
    aux = str(uuid.uuid4())
    late_date = (today-timedelta(days=1)).isoformat()
    req(drafts+"/"+aux,200,"PUT",{**pre,"invoiceDate":late_date,"dueDate":late_date},csrf=True)
    req(drafts+"/"+aux+"/issue-test",200,"POST",{"version":1},csrf=True)
    finance_browser_source = credit_test_source
    received = finance+"/receipts/"
    test_balance = lambda invoice: next(row for row in req(finance+"/receivables?mode=TEST") if row["invoice_id"] == invoice)
    assert test_balance(aux)["overdue"]
    receipt_id = str(uuid.uuid4())
    record = {"mode":"TEST","partnerId":partner_id,"paidOn":today.isoformat(),"currency":"EUR","amount":"2.00",
              "note":"Vzorčno nakazilo","allocations":[{"invoiceId":credit_test_source,"amount":"0.50"}]}
    req(received+receipt_id,403,"PUT",record)
    req(f"/api/v1/organizations/{other_org}/finance/receipts/{receipt_id}",403,"PUT",record,csrf=True)
    for invalid in [{"paidOn":(today+timedelta(days=1)).isoformat()},{"paidOn":late_date},{"currency":"USD"},
                    {"amount":"2.0001"},{"partnerId":str(uuid.uuid4())},
                    {"allocations":[{"invoiceId":pre_path.rsplit("/",1)[-1],"amount":"0.50"}]},
                    {"mode":"OFFICIAL"}]:
        req(received+receipt_id,400,"PUT",{**record,**invalid},csrf=True)
    req(received+receipt_id,409,"PUT",{**record,"amount":"0.25"},csrf=True)
    saved_receipt=req(received+receipt_id,200,"PUT",record,csrf=True)
    assert saved_receipt["unallocated_total"] == "1.50" and saved_receipt["allocated_total"] == "0.50"
    assert req(received+receipt_id,200,"PUT",record,csrf=True) == saved_receipt
    assert test_balance(credit_test_source)["open_total"] == "1.05"
    assert test_balance(credit_test_source)["payment_status"] == "PARTIAL"
    assert req(finance+"/receipts") == []
    req(received+receipt_id,409,"PUT",{**record,"note":"Different"},csrf=True)
    batch_path=received+receipt_id+"/allocations/"+str(uuid.uuid4())
    batch={"allocations":[{"invoiceId":credit_test_source,"amount":"0.60"},{"invoiceId":aux,"amount":"0.90"}]}
    match_result=req(batch_path,200,"PUT",batch,csrf=True)
    assert match_result["unallocated_total"] == "0.00"
    assert req(batch_path,200,"PUT",batch,csrf=True) == match_result
    req(batch_path,409,"PUT",{"allocations":[{"invoiceId":aux,"amount":"0.90"}]},csrf=True)
    assert test_balance(credit_test_source)["open_total"] == "0.45"
    assert test_balance(aux)["open_total"] == "0.65"
    def race_payment(_):
        path=received+str(uuid.uuid4())
        body={**record,"amount":"0.65","allocations":[{"invoiceId":aux,"amount":"0.65"}]}
        try:
            return req(path,200,"PUT",body,csrf=True)["id"]
        except AssertionError as e:
            assert e.args[0][2] == 409, e
            return None
    with ThreadPoolExecutor(max_workers=5) as pool:
        races=list(pool.map(race_payment,range(5)))
    assert sum(x is not None for x in races) == 1
    assert test_balance(aux)["payment_status"] == "PAID" and not test_balance(aux)["overdue"]
    voided_receipt=req(received+receipt_id+"/void",200,"PUT",{"reason":"Vzorčna razveljavitev"},csrf=True)
    assert voided_receipt["voided_at"] and len(voided_receipt["allocations"]) == 3
    assert req(received+receipt_id+"/void",200,"PUT",{"reason":"Vzorčna razveljavitev"},csrf=True) == voided_receipt
    assert test_balance(credit_test_source)["open_total"] == "1.55"
    assert test_balance(aux)["open_total"] == "0.90"
    assert req(drafts+"/"+credit_test_source+"/test-issuance") == original_credit_snapshot
    req(f"/api/v1/organizations/{other_org}/finance/receipts/{receipt_id}",403)
    print("Finance passed: exact partial and multi-invoice allocation, concurrent overpayment guard, void audit, overdue and TEST isolation")
else:
    req(finance + "/receivables?mode=TEST",404)
    req(finance + "/receipts?mode=TEST",404)
    print("TEST finance mode is disabled")
# The official summary must stay empty even when TEST mode has open invoices.
snapshot_before=datetime.now(ZoneInfo("Europe/Ljubljana")).date().isoformat()
summary=req(finance + "/receivables/summary")
assert summary.pop("asOf") in (snapshot_before,datetime.now(ZoneInfo("Europe/Ljubljana")).date().isoformat())
assert summary == {"currency":"EUR","outstanding":"0.00","overdue":"0.00"}, summary
req(f"/api/v1/organizations/{other_org}/finance/receivables/summary",403)
from expense_smoke import verify_expenses
asset_expense = verify_expenses(req, http, base, api, other_org, partner_id)
from asset_smoke import verify_assets
verify_assets(req, api, other_org, asset_expense)
from annual_report_smoke import verify_annual_report
verify_annual_report(req, http, base, api, other_org, partner_id)
from catalog_csv_smoke import verify_catalog_csv
verify_catalog_csv(req, api, other_org, unit_id, product["code"])

from tax_review_smoke import verify_tax_review
verify_tax_review(req, base, api, other_org)
from annual_xml_gate_smoke import verify_annual_xml_gate
verify_annual_xml_gate(req, http, base, api)
from tax_archive_smoke import verify_tax_archive
verify_tax_archive(req, http, base, api, other_org)
from tax_calendar_smoke import verify_tax_calendar
verify_tax_calendar(req, api, other_org)
from revenue_evidence_smoke import verify_revenue_evidence
verify_revenue_evidence(req, api, other_org)

from partner_activity_smoke import verify_partner_activity
linked_records=verify_partner_activity(req,api,other_org,partner_id,pre_path.rsplit("/",1)[-1],
    quote_id,contract_id,asset_expense,receipt_id if cfg["testIssuance"] else None)

req(api+"/invoice-delivery/TEST/"+pre_path.rsplit("/",1)[-1],404)

if os.environ.get("MYBIZ_TEST_BROWSER") == "true":
    from invoice_browser_smoke import verify_final_review
    archived_copy_partner, archived_copy_source = str(uuid.uuid4()), str(uuid.uuid4())
    archived_profile={"name":"Synthetic archived copy customer","country":"SI","kind":"CUSTOMER",
                      "paymentDays":45,"discount":"0","active":True}
    req(api+"/partners/"+archived_copy_partner,200,"PUT",archived_profile,csrf=True)
    req(drafts+"/"+archived_copy_source,200,"PUT",{**pre,"partnerId":archived_copy_partner},csrf=True)
    req(api+"/partners/"+archived_copy_partner,200,"PUT",{**archived_profile,"active":False},csrf=True)
    verify_final_review(base, os.environ["MYBIZ_OWNER_USERNAME"], os.environ["MYBIZ_OWNER_PASSWORD"],
                        peek["buyer"]["name"], pre_path.rsplit("/", 1)[-1], cfg["testIssuance"], credit_test_source, finance_browser_source, linked_records, archived_copy_source)
# Reviewed acceptance uses the same validated snapshot but never occupies official numbering.
reviewed_id=str(uuid.uuid4())
reviewed_path=drafts+"/"+reviewed_id
reviewed=req(reviewed_path,200,"PUT",{**pre,"serviceDate":today.isoformat()},csrf=True)
review=req(reviewed_path+"/official-preview?version="+str(reviewed["version"]))
review_confirmation={**confirmation,"version":reviewed["version"],"reviewFingerprint":review["reviewFingerprint"]}
issue_reviewed=reviewed_path+"/issue-reviewed"
assert cfg["reviewedIssuance"] is True
req(issue_reviewed,403,"POST",review_confirmation)
req(issue_reviewed,400,"POST",{**review_confirmation,"acknowledged":False},csrf=True)
req(issue_reviewed,409,"POST",{**review_confirmation,"reviewFingerprint":"0"*64},csrf=True)
req(reviewed_path+"/test-issuance",404)
req(f"/api/v1/organizations/{other_org}/invoice-drafts/{reviewed_id}/issue-reviewed",
    403,"POST",review_confirmation,csrf=True)
frozen_review=req(issue_reviewed,200,"POST",review_confirmation,csrf=True)
assert frozen_review["mode"]=="TEST" and frozen_review["test_number"].startswith("TEST-")
assert req(issue_reviewed,200,"POST",review_confirmation,csrf=True)==frozen_review
req(issue_reviewed,409,"POST",{**review_confirmation,"reviewFingerprint":"0"*64},csrf=True)
req(reviewed_path,409,"PUT",{**pre,"version":reviewed["version"],"serviceDate":today.isoformat()},csrf=True)
assert req(reviewed_path+"/test-issuance")["total"]==review["total"]
req(api+"/booked-invoices/"+reviewed_id,404)
pdf=req(reviewed_path+"/test-issuance/pdf?locale=sl")
if shutil.which("pdftotext"):
    extracted=subprocess.check_output(["pdftotext","-","-"],input=pdf).decode()
    assert all(x in extracted for x in ("TESTNI RAČUN","Ni veljaven račun",frozen_review["test_number"],"94. členu","IBAN:"))
print("Reviewed issuance passed independently of legacy test flag: review, numbered PDF, idempotency, and official isolation")

assert req(preview_path) == peek and req(pre_path)["version"] == 2 and not req(pre_path)["test_issuance"]
req(pre_path + "/official-preview?version=1", 409)
req(pre_path + "/official-preview?version=0", 400)
req(drafts + "/" + str(uuid.uuid4()) + "/official-preview?version=1", 404)
req(f"/api/v1/organizations/{other_org}/invoice-drafts/{pre_path.split('/')[-1]}/official-preview?version=2", 403)
req(vat_path, 200, "PUT", {"expectedRevision": confirmed["revision"], "status": "UNCONFIRMED"}, csrf=True)
assert "VAT_STATUS_UNVERIFIED" in req(pre_path + "/issue-readiness")["activationBlocks"]
req(preview_path, 409)
if cfg["testIssuance"]:
    req(rehearsal_path, 409, "POST", confirmation, csrf=True)
print("Official invoice preview passed: saved amount, dates, tenant access, stale version and revoked VAT")
print("Invoice VAT settings smoke passed: owner attestation, validity, stale writes and live issuance lock")
req(f"/api/v1/organizations/{other_org}/invoice-drafts/{pre_path.split('/')[-1]}/issue-readiness", 403)
print("Invoice readiness smoke passed: service date, complete data, tenant access and live issuance block")

expected_test_mode = os.environ.get("MYBIZ_EXPECT_TEST_ISSUANCE")
if expected_test_mode is not None:
    assert cfg["testIssuance"] == (expected_test_mode == "true"), cfg
issue_path = path + "/issue-test"
if cfg["testIssuance"]:
    req(issue_path, 403, "POST", {"version": 2})
    req(issue_path, 409, "POST", {"version": 1}, csrf=True)

    def issue(pair):
        draft_path, version = pair
        return req(draft_path + "/issue-test", 200, "POST", {"version": version}, csrf=True)

    # Repeated, concurrent requests against the same draft use exactly one number.
    with ThreadPoolExecutor(max_workers=5) as pool:
        repeated = list(pool.map(issue, [(path, 2)] * 8))
    assert all(value == repeated[0] for value in repeated)
    first = repeated[0]["test_number"]
    assert first.startswith("TEST-") and repeated[0]["mode"] == "TEST"
    snapshot_path = path + "/test-issuance"
    snapshot = req(snapshot_path)
    local_pdf = req(snapshot_path + "/pdf?locale=sl")
    english_pdf = req(snapshot_path + "/pdf?locale=en")
    assert local_pdf != english_pdf
    if os.environ.get("MYBIZ_SMTP_REHEARSAL") == "true":
        from smtp_rehearsal import verify_invoice_mail_rehearsal
        verify_invoice_mail_rehearsal(local_pdf,first+"-sl.pdf",english_pdf,first+"-en.pdf")

    from delivery_smoke import verify_delivery
    verify_delivery(req,api,other_org,draft_id,snapshot["issuedOn"])
    assert req(snapshot_path)==snapshot
    assert req(snapshot_path + "/pdf?locale=sl").startswith(b"%PDF-")

    req(snapshot_path + "/pdf?locale=unsupported", 400)
    req(f"/api/v1/organizations/{other_org}/invoice-drafts/{draft_id}/test-issuance/pdf", 403)
    assert snapshot["buyer"]["name"] == "Test Customer"
    assert snapshot["lines"][0]["description"] == "Manual\nsecond line"
    assert snapshot["number"] == first and snapshot["total"] == "1.55"
    req(api + "/partners/" + partner_id, 200, "PUT", {
        "name": "Renamed Customer", "country": "SI", "kind": "CUSTOMER",
        "paymentDays": 10, "discount": "0", "active": True,
    }, csrf=True)
    assert req(snapshot_path) == snapshot
    req(path, 409, "PUT", {**edited, "version": 2}, csrf=True)
    assert req(path)["test_issuance"]["test_number"] == first
    req(path+"/draft-pdf?version=2",409)
    req(f"/api/v1/organizations/{other_org}/invoice-drafts/{draft_id}/test-issuance", 403)

    more = [drafts + "/" + str(uuid.uuid4()) for _ in range(3)]
    for target in more:
        req(target, 200, "PUT", draft, csrf=True)
    with ThreadPoolExecutor(max_workers=3) as pool:
        issued = list(pool.map(issue, [(target, 1) for target in more]))
    start = int(first.rsplit("-", 1)[1])
    assert sorted(int(x["test_number"].rsplit("-", 1)[1]) for x in issued) == [start+1,start+2,start+3]
    assert req(issue_path, 200, "POST", {"version": 2}, csrf=True)["test_number"] == first
    print("Test invoice smoke passed: concurrent retries, gap-free allocation, frozen drafts and immutable snapshots")
else:
    req(issue_path, 404, "POST", {"version": 2}, csrf=True)
    req(path + "/test-issuance/pdf", 404)
    req(api+"/invoice-delivery/TEST/"+draft_id,404)
    print("Test invoice endpoint is disabled")

from branding_smoke import verify_branding
verify_branding(req,http,base,api,other_org,quote,draft,cfg["testIssuance"])

# Range stays explicit from the draft through review, numbering, and both PDFs.
service_end=today.replace(day=1)-timedelta(days=1)
service_start=service_end.replace(day=1)
period_buyer=str(uuid.uuid4())
req(api+"/partners/"+period_buyer,200,"PUT",{"name":"Period customer","country":"SI","kind":"CUSTOMER","address":"Vzorčna ulica 1",
    "postalCode":"1000","city":"Ljubljana","paymentDays":10,"discount":"0","active":True},csrf=True)
current_vat=req(vat_path)
req(vat_path,200,"PUT",{**attestation,"expectedRevision":current_vat["revision"],"validFrom":service_start.isoformat()},csrf=True)
period_args={**pre,"partnerId":period_buyer,"serviceStartDate":service_start.isoformat(),"serviceDate":service_end.isoformat()}
period_path=drafts+"/"+str(uuid.uuid4())
req(period_path,400,"PUT",{**period_args,"serviceStartDate":today.isoformat()},csrf=True)
planned_path=drafts+"/"+str(uuid.uuid4())
req(planned_path,200,"PUT",{**period_args,"serviceDate":(today+timedelta(days=1)).isoformat()},csrf=True)
assert "SERVICE_DATE" in req(planned_path+"/issue-readiness")["errors"]
range_saved=req(period_path,200,"PUT",period_args,csrf=True)
assert range_saved["service_start_date"]==req(period_path)["service_start_date"]==service_start.isoformat()
draft_pdf=req(period_path+"/draft-pdf?version=1&locale=en")
reviewed_period=req(period_path+"/official-preview?version=1")
assert reviewed_period["issuedOn"]==today.isoformat() and reviewed_period["serviceDate"]==service_end.isoformat()
assert reviewed_period["serviceStartDate"]==service_start.isoformat()
req(period_path+"/issue-reviewed",200,"POST",{"version":1,"reviewFingerprint":reviewed_period["reviewFingerprint"],"acknowledged":True},csrf=True)
range_snapshot=req(period_path+"/test-issuance")
assert range_snapshot["serviceStartDate"]==service_start.isoformat() and range_snapshot["serviceDate"]==service_end.isoformat()
numbered_pdf=req(period_path+"/test-issuance/pdf?locale=en")
if shutil.which("pdftotext"):
    for pdf in (draft_pdf,numbered_pdf):
        extracted=subprocess.check_output(["pdftotext","-","-"],input=pdf).decode()
        assert all(x in extracted for x in ("SERVICE PERIOD",service_start.isoformat(),service_end.isoformat()))
print("Service range smoke passed: exact dates on draft, preview, numbered test snapshot and PDF")

# Read PDFBox's page drawing commands, not logo pixels or local PDF viewers.
import re
import zlib

def document_palette(pdf):
    rgb = set()
    for match in re.finditer(rb"(?m)^stream\r?\n([\s\S]*?)\r?\nendstream\b", pdf):
        data = match.group(1)
        try:
            data = zlib.decompress(data)
        except zlib.error:
            pass
        for command in re.finditer(rb"(?m)^([0-9.]+) +([0-9.]+) +([0-9.]+) +(?:rg|sc|scn) *\r?$", data):
            rgb.add(tuple(float(channel) for channel in command.groups()))
    return rgb

for pdf in (draft_pdf, numbered_pdf, sl_quote_pdf):
    colors = document_palette(pdf)
    for target in ((38/255,53/255,78/255),(237/255,242/255,251/255)):
        assert any(max(abs(x-y) for x,y in zip(rgb,target)) < .001 for rgb in colors), (target, colors)
    assert not any(g > r+.006 and g > b+.006 for r,g,b in colors), colors
print("PDF palette passed: draft, numbered invoice and quote use blue-gray with no green drawing colors")

# The worklist separates persisted states and destructive actions are versioned and owner-only.
editable_id=str(uuid.uuid4())
editable_path=drafts+"/"+editable_id
editable_draft=req(editable_path,200,"PUT",period_args,csrf=True)
assert any(x["id"]==editable_id for x in req(drafts+"?stage=DRAFT"))
assert any(x["id"]==period_path.rsplit("/",1)[1] for x in req(drafts+"?stage=TEST"))
assert all(not x["test_number"] for x in req(drafts+"?stage=DRAFT"))
assert all(x["official_reference"] for x in req(drafts+"?stage=ISSUED"))
req(drafts+"?stage=invalid",400)
req(editable_path+"?version=1",403,"DELETE")
req(f"/api/v1/organizations/{other_org}/invoice-drafts/{editable_id}?version=1",403,"DELETE",csrf=True)
req(editable_path+"?version=2",409,"DELETE",csrf=True)
req(editable_path+"?version="+str(editable_draft["version"]),204,"DELETE",csrf=True)
req(editable_path,404)
req(period_path+"?version=1",409,"DELETE",csrf=True)
assert req(period_path+"/test-issuance")==range_snapshot
print("Invoice worklist passed: separate lifecycle states, scoped draft deletion, locked test record")

# Normal workspace excludes rehearsals; searching is tenant-scoped and spans server pages.
assert all(not x["test_number"] for x in req(drafts+"?stage=WORK"))
number=range_snapshot["number"]
matching=req(drafts+"?stage=TEST&q="+urllib.parse.quote(number))
assert [i["test_number"] for i in matching]==[number]
assert not req(drafts+"?stage=WORK&q="+urllib.parse.quote(number))
assert any(i["test_number"]==number for i in req(drafts+"?stage=TEST&q=period%20customer"))
assert not req(drafts+"?stage=TEST&q=%25")
print("Invoice lookup passed: exact invoice number, case-insensitive customer, literal search, and separate rehearsal workspace")

from test_admin_maintenance import verify_test_maintenance
verify_test_maintenance(req,api,other_org,period_path,range_snapshot,planned_path)

if os.environ.get("MYBIZ_DOMESTIC_VAT_SMOKE") == "true":
    from test_domestic_standard_vat import verify_domestic_vat
    verify_domestic_vat(req, api)

from contract_lifecycle_smoke import verify_contract_lifecycle
verify_contract_lifecycle(req, api, other_org)

if os.environ.get("MYBIZ_LIVE_INVOICE_SMOKE") == "true":
    from test_live_invoice import verify_live_invoice
    verify_live_invoice(req,api)
    if os.environ.get("MYBIZ_TEST_BROWSER") == "true":
        from contract_lifecycle_smoke import verify_contract_browser
        verify_contract_browser(req, api, base, os.environ["MYBIZ_OWNER_USERNAME"], os.environ["MYBIZ_OWNER_PASSWORD"])
