"""Authenticated invoice smoke test. Use only a disposable database."""
import http.cookiejar
import json
import os
import urllib.error
import urllib.parse
import urllib.request
import uuid

base = os.environ.get("MYBIZ_TEST_URL", "http://127.0.0.1:8088")
http = urllib.request.build_opener(
    urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
)


def req(path, expected=200, method="GET", body=None, csrf=False, form=False):
    headers = {}
    if csrf:
        token = req("/api/v1/auth/csrf")
        headers[token["headerName"]] = token["token"]
    if body is not None:
        if form:
            body = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            body = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
    request = urllib.request.Request(base + path, body, headers, method=method)
    try:
        with http.open(request, timeout=10) as response:
            status, data = response.status, response.read()
    except urllib.error.HTTPError as error:
        status, data = error.code, error.read()
    assert status == expected, (method, path, status, expected, data[:200])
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
print("Invoice draft smoke passed: CSRF, create, preview totals, catalog independence, reorder, stale write, tenant access")
