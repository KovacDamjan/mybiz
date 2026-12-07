"""Only synthetic data, for the fixed local TLS origin of the package rehearsal."""
from base64 import b32decode
from hashlib import sha1, sha256
import hmac
import http.cookiejar
import json
import os
from pathlib import Path
import ssl
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from uuid import uuid4

mode, path = sys.argv[1:]
assert mode in ("create", "reopen", "upgrade-create", "upgrade-reopen", "mfa-enroll", "mfa-wrong-key")
origin = "https://localhost:18443"
ctx = ssl.create_default_context(cafile=os.environ["SSL_CERT_FILE"])
jar = http.cookiejar.CookieJar()
http = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=ctx),
                                  urllib.request.HTTPCookieProcessor(jar))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


without_cookie_jar = urllib.request.build_opener(urllib.request.ProxyHandler({}),
    urllib.request.HTTPSHandler(context=ctx), NoRedirect())


def request(path, expected=200, method="GET", data=None, csrf=False, form=False):
    headers = {}
    if csrf:
        token = request("/api/v1/auth/csrf")
        headers[token["headerName"]] = token["token"]
    if data is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
        data = (urllib.parse.urlencode(data) if form else json.dumps(data)).encode()
    msg = urllib.request.Request(origin+path, data, headers, method=method)
    try:
        with http.open(msg, timeout=10) as response:
            status, body = response.status, response.read()
    except urllib.error.HTTPError as ex:
        status, body = ex.code, ex.read()
    assert status == expected, (method, path, status, expected)
    return json.loads(body) if status == 200 and body else None


ARCHIVED_XML = {
    "RECEIPT": ("ci-synthetic-receipt.xml",
        b'<?xml version="1.0" encoding="UTF-8"?><SyntheticReceipt>Do not file</SyntheticReceipt>\n'),
    "RETURN_COPY": ("ci-synthetic-return.xml", b"\xfe\xff" +
        ('<?xml version="1.0" encoding="UTF-16"?>\r\n'
         '<SyntheticReturn>Preizkus, ni za oddajo: Š</SyntheticReturn>\r\n').encode("utf-16-be")),
}


def upload_archive(entry):
    expected = {}
    for slot, (name, data) in ARCHIVED_XML.items():
        csrf = request("/api/v1/auth/csrf")
        msg = urllib.request.Request(f"{origin}{entry}/files/{slot}?name={name}", data,
            {"Content-Type":"application/octet-stream",csrf["headerName"]:csrf["token"]}, method="PUT")
        with http.open(msg, timeout=10) as response:
            assert response.status == 200
            meta = json.load(response)["files"]
        expected[slot] = {"slot":slot,"file_name":name,"format":"XML",
                          "sha256":sha256(data).hexdigest(),"size":len(data)}
        assert len(meta) == len(expected) and {item["slot"]:item for item in meta} == expected, meta


def verify_archive(entry):
    for slot, (name, data) in ARCHIVED_XML.items():
        endpoint = f"{origin}{entry}/files/{slot}"
        with http.open(endpoint, timeout=10) as response:
            assert response.status == 200
            assert response.headers.get_content_type() == "application/octet-stream"
            assert response.headers["Content-Disposition"] == f'attachment; filename="{name}"'
            assert response.headers["X-Content-Type-Options"] == "nosniff"
            assert "no-store" in response.headers["Cache-Control"]
            assert int(response.headers["Content-Length"]) == len(data)
            assert response.read(len(data)+1) == data


def verify_archive_denied(entry, cookie_header=None):
    for slot, (name, data) in ARCHIVED_XML.items():
        endpoint = f"{origin}{entry}/files/{slot}"
        msg = urllib.request.Request(endpoint, headers={"Cookie": cookie_header} if cookie_header else {})
        try:
            without_cookie_jar.open(msg, timeout=10).close()
        except urllib.error.HTTPError as error:
            with error:
                assert error.code == 401, (slot, error.code)
                assert not error.headers.get("Content-Disposition"), slot
                assert error.headers.get_content_type() != "application/octet-stream", slot
                body = error.read(65537)
                assert len(body) <= 65536 and name.encode() not in body and data not in body, slot
        else:
            raise AssertionError(f"Synthetic {slot} unexpectedly available without owner login")


def current_code(seed, offset):
    while True:
        now = time.time()
        step = int(now // 30)
        remaining = (step + 1) * 30 - now
        if remaining > 5:
            break
        time.sleep(remaining + 0.05)
    raw = hmac.new(b32decode(seed), struct.pack(">Q",step+offset), sha1).digest()
    off = raw[-1] & 15
    value = struct.unpack(">I",raw[off:off+4])[0] & 0x7fffffff
    return f"{value % 1000000:06d}"


identity_data = {"username":os.environ["MYBIZ_REHEARSAL_OWNER"],
                 "password":os.environ["MYBIZ_REHEARSAL_PASSWORD"]}
factor = os.environ.get("MYBIZ_REHEARSAL_FACTOR_FIXTURE")
request("/api/v1/auth/me", 401)
if mode == "mfa-enroll":
    assert factor
    request("/api/v1/auth/login",204,"POST",identity_data,csrf=True,form=True)
    enrollment=request("/api/v1/auth/mfa/enroll",200,"POST",{"password":identity_data["password"]},csrf=True)
    saved=request("/api/v1/auth/mfa/enable",200,"POST",
        {"id":enrollment["id"],"code":current_code(enrollment["secret"],-1)},csrf=True)
    assert len(set(saved["codes"]))==10
    request("/api/v1/auth/me",401)
    # This synthetic secret stays only in the private disposable scratch directory.
    fd=os.open(factor,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,"w") as out:
        out.write(enrollment["secret"])
    print("Package MFA enrolled on the synthetic owner; pre-enrollment session revoked.")
    sys.exit(0)

if factor:
    seed=Path(factor).read_text()
    request("/api/v1/auth/login",428,"POST",identity_data,csrf=True,form=True)
    request("/api/v1/auth/me",401)
    attempt={**identity_data,"secondFactor":current_code(seed,0)}
    if mode == "mfa-wrong-key":
        request("/api/v1/auth/login",401,"POST",attempt,csrf=True,form=True)
        request("/api/v1/auth/me",401)
        print("Package recovery with a different key rejects the original authenticator.")
        sys.exit(0)
    request("/api/v1/auth/login",204,"POST",attempt,csrf=True,form=True)
    state=request("/api/v1/auth/mfa",200)
    assert state["enabled"] and state["recoveryRemaining"]==10
else:
    assert mode != "mfa-wrong-key"
    request("/api/v1/auth/login",204,"POST",identity_data,csrf=True,form=True)
assert any(c.secure and (c.has_nonstandard_attr("HttpOnly") or c.has_nonstandard_attr("HTTPOnly"))
    for c in jar if c.name=="JSESSIONID"), "Secure HttpOnly session cookie was not set"
identity = request("/api/v1/auth/me")
assert len(identity["organizations"]) == 1 and identity["organizations"][0]["role"] == "OWNER"
api = "/api/v1/organizations/"+identity["organizations"][0]["id"]
expect_test = os.environ.get("MYBIZ_PACKAGE_EXPECT_TEST_ISSUANCE", "false")
assert expect_test in ("true", "false")
assert request(api+"/invoice-drafts/capabilities")["testIssuance"] is (expect_test == "true")
tax = api+"/tax/annual-review/2025"
archive = api+"/tax/filing-archive/2025"
plan = api+"/reports/annual/targets/2026"
request(tax+"/xml",404)
request(api+"/tax/annual-review/2026/xml",404)
request(api+"/tax/annual-review/2027/xml",404)
if mode in ("create", "upgrade-create"):
    partner, draft = str(uuid4()), str(uuid4())
    request(api+"/partners/"+partner, 200, "PUT", {"name":"CI synthetic only", "kind":"CUSTOMER",
        "country":"SI","active":True,"paymentDays":10,"discount":"0"}, csrf=True)
    stored = request(api+"/invoice-drafts/"+draft, 200, "PUT", {"version":0,"partnerId":partner,
        "invoiceDate":"2026-01-02","dueDate":"2026-01-12","serviceDate":"2026-01-02","notes":"CI persistence only",
        "documentDiscount":"0","lines":[{"description":"CI service","unit":"h","quantity":"1","price":"1.55","discount":"0"}]}, csrf=True)
    if expect_test == "true":
        test_path = api+"/invoice-drafts/"+str(uuid4())
        sample = request(test_path,200,"PUT",{"version":0,"partnerId":partner,
            "invoiceDate":"2026-01-02","dueDate":"2026-01-12","serviceDate":"2026-01-02",
            "documentDiscount":"0","lines":[{"description":"Synthetic trial","unit":"h","quantity":"1","price":"1.55","discount":"0"}]},csrf=True)
        result = request(test_path+"/issue-test",200,"POST",{"version":sample["version"]},csrf=True)
        assert result["test_number"].startswith("TEST-") and result["mode"] == "TEST"
        for locale in ("sl","en"):
            with http.open(origin+test_path+"/test-issuance/pdf?locale="+locale,timeout=10) as response:
                assert response.headers.get_content_type() == "application/pdf"
                assert result["test_number"] in response.headers["Content-Disposition"]
                assert response.read(5) == b"%PDF-"
    target = None
    if mode == "upgrade-create":
        request(plan,404)
    else:
        target = request(plan,200,"PUT",{"expectedRevision":0,"amount":"1200.01"},csrf=True)
        assert target=={"year":2026,"revision":1,"amount":"1200.01"}
    period = {"periodStart":"2025-01-01","periodEnd":"2025-12-31"}
    inputs = {"schemaVersion":1, **period, "regime":"NORMIRANI","insurance":"PART_TIME",
        "accountingRevenue":"14400.01","revenueSource":"Synthetic review only",
        "advancesAssessed":"0","advancesPaid":"12.20","contributionsRecorded":"0",
        "reconciliationSource":"Synthetic payment evidence",
        "advanceEvidence":{**period,"source":"Synthetic assessment separate from payments"},
        "disclosure":{"choice":"NONE","source":"Synthetic fixture only","entries":[]}}
    review = request(tax+"/revisions/"+str(uuid4()),200,"PUT",
        {"expectedRevision":0,"reviewed":True,"inputs":inputs},csrf=True)
    assert review["revision"]==1 and review["status"]=="INPUTS_REVIEWED" and not review["filingAvailable"]
    assert review["inputs"]["advancesAssessed"]=="0.00" and review["inputs"]["advancesPaid"]=="12.20"
    filing_id = str(uuid4())
    entry = archive+"/"+filing_id
    body = {"kind":"ORIGINAL","edpReference":"EDP-CI-SYNTHETIC-01","filedOn":"2026-03-07",
            "reviewRevision":1,"note":"Synthetic local archive, not submitted"}
    request(entry,200,"PUT",body,csrf=True)
    upload_archive(entry)
    invalid = request(entry+"/invalidate",200,"PUT",{"reason":"Synthetic invalidation"},csrf=True)
    assert invalid["invalid_reason"]=="Synthetic invalidation" and invalid["review_revision"]==1
    later = request(tax+"/revisions/"+str(uuid4()),200,"PUT",
        {"expectedRevision":1,"reviewed":False,"inputs":{**inputs,"accountingRevenue":"14000.00"}},csrf=True)
    assert later["revision"]==2 and later["status"]=="DRAFT"
    assert request(tax+"?revision=1")==review
    Path(path).write_text(json.dumps({"draft":stored,"review":review,"later":later,"filing":invalid,"filingId":filing_id,"target":target}))
else:
    expected = json.loads(Path(path).read_text())
    assert request(api+"/invoice-drafts/"+expected["draft"]["id"]) == expected["draft"]
    if mode == "upgrade-reopen":
        assert expected["target"] is None
        assert request(plan)=={"year":2026,"revision":0,"amount":None}
        target=request(plan,200,"PUT",{"expectedRevision":0,"amount":"1200.01"},csrf=True)
        assert target=={"year":2026,"revision":1,"amount":"1200.01"} and request(plan)==target
        expected["target"]=target

    def assert_review(actual, saved):
        if mode == "upgrade-reopen":
            # The later API may include these extra, unpopulated fields; old
            # stored values and dates must still compare exactly.
            for body, key in ((actual,"calendarStart"),(actual["inputs"],"initialAdvanceEstimate")):
                if key not in (saved if body is actual else saved["inputs"]):
                    assert body.pop(key,None) is None
        assert actual==saved

    assert request(plan)==expected["target"]
    assert_review(request(tax+"?revision=1"),expected["review"])
    assert_review(request(tax),expected["later"])
    entry = archive+"/"+expected["filingId"]
    assert request(entry)==expected["filing"]
verify_archive(entry)
verify_archive_denied(entry)
# Verify server-side logout, not merely removal of the local test cookie.
archive_url = urllib.request.Request(f"{origin}{entry}/files/RECEIPT")
jar.add_cookie_header(archive_url)
old_cookie = archive_url.get_header("Cookie")
assert old_cookie and "JSESSIONID=" in old_cookie
request("/api/v1/auth/logout",204,"POST",csrf=True)
request("/api/v1/auth/me",401)
verify_archive_denied(entry, old_cookie)
print(f"Package {mode}: HTTPS owner, invoice draft, annual target, review history, two exact protected synthetic XML files and session revocation."
      + (" Original authenticator worked; all recovery codes remain unused." if factor else ""))
