"""Only synthetic data, for the fixed local TLS origin of the package rehearsal."""
import http.cookiejar
import json
import os
from pathlib import Path
import ssl
import sys
import urllib.error
import urllib.parse
import urllib.request
from uuid import uuid4

mode, path = sys.argv[1:]
assert mode in ("create", "reopen")
origin = "https://localhost:18443"
ctx = ssl.create_default_context(cafile=os.environ["SSL_CERT_FILE"])
jar = http.cookiejar.CookieJar()
http = urllib.request.build_opener(urllib.request.HTTPSHandler(context=ctx), urllib.request.HTTPCookieProcessor(jar))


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


request("/api/v1/auth/me", 401)
request("/api/v1/auth/login", 204, "POST", {"username":os.environ["MYBIZ_REHEARSAL_OWNER"],
    "password":os.environ["MYBIZ_REHEARSAL_PASSWORD"]}, csrf=True, form=True)
assert any(c.secure and (c.has_nonstandard_attr("HttpOnly") or c.has_nonstandard_attr("HTTPOnly"))
    for c in jar if c.name=="JSESSIONID"), "Secure HttpOnly session cookie was not set"
identity = request("/api/v1/auth/me")
assert len(identity["organizations"]) == 1 and identity["organizations"][0]["role"] == "OWNER"
api = "/api/v1/organizations/"+identity["organizations"][0]["id"]
assert request(api+"/invoice-drafts/capabilities")["testIssuance"] is False
if mode == "create":
    partner, draft = str(uuid4()), str(uuid4())
    request(api+"/partners/"+partner, 200, "PUT", {"name":"CI synthetic only", "kind":"CUSTOMER",
        "country":"SI","active":True,"paymentDays":10,"discount":"0"}, csrf=True)
    stored = request(api+"/invoice-drafts/"+draft, 200, "PUT", {"version":0,"partnerId":partner,
        "invoiceDate":"2026-01-02","dueDate":"2026-01-12","serviceDate":"2026-01-02","notes":"CI persistence only",
        "documentDiscount":"0","lines":[{"description":"CI service","unit":"h","quantity":"1","price":"1.55","discount":"0"}]}, csrf=True)
    Path(path).write_text(json.dumps(stored))
else:
    expected = json.loads(Path(path).read_text())
    assert request(api+"/invoice-drafts/"+expected["id"]) == expected
request("/api/v1/auth/logout",204,"POST",csrf=True)
request("/api/v1/auth/me",401)
