"""One-time owner reset on a dedicated, disposable application only."""
from decimal import Decimal
import http.cookiejar
import json
import os
import urllib.error
import urllib.parse
import urllib.request
from uuid import uuid4

if os.environ.get("MYBIZ_RUN_SYNTHETIC_RESET") != "true":
    raise SystemExit("Synthetic reset smoke requires an explicitly disposable installation.")
base=os.environ.get("MYBIZ_TEST_URL","http://127.0.0.1:8088")
http=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def req(path, expected=200, method="GET", body=None, csrf=False, form=False):
    headers={}
    if csrf:
        csrf_token=req("/api/v1/auth/csrf")
        headers[csrf_token["headerName"]]=csrf_token["token"]
    if body is not None:
        headers["Content-Type"]="application/x-www-form-urlencoded" if form else "application/json"
        body=(urllib.parse.urlencode(body) if form else json.dumps(body)).encode()
    try:
        with http.open(urllib.request.Request(base+path,body,headers,method=method),timeout=15) as result:
            status=result.status
            data=result.read()
            if result.headers.get_content_type()=="application/pdf":
                assert status==expected and data.startswith(b"%PDF-")
                return data
    except urllib.error.HTTPError as error:
        status=error.code
        data=error.read()
    assert status in (expected if isinstance(expected,tuple) else (expected,)),(path,status,expected,data[:160])
    return json.loads(data) if status==200 and data else None


req("/api/v1/auth/login",204,"POST",{"username":os.environ["MYBIZ_OWNER_USERNAME"],
    "password":os.environ["MYBIZ_OWNER_PASSWORD"]},csrf=True,form=True)
owner=req("/api/v1/auth/me")
api="/api/v1/organizations/"+owner["organizations"][0]["id"]
path=api+"/administration/synthetic-reset"

if os.environ.get("MYBIZ_RESET_CREATE_FIXTURE")=="true":
    from test_live_invoice import verify_live_invoice
    verify_live_invoice(req,api)
    req(api+"/products/"+str(uuid4())+"/service",200,"PUT",
        {"code":"RESET-DEMO","name":"Fictional reset service","description":"","price":"122",
         "discount":"0","vatRateCode":"STANDARD_22","active":True},csrf=True)

cfg=req(path)
assert cfg["armed"] and cfg["supported"] and not cfg["used"] and cfg["counts"]["issued"]>=2,cfg
assert cfg["counts"]["partners"]>0 and cfg["counts"]["services"]>0
body={"token":os.environ["MYBIZ_SYNTHETIC_RESET_TOKEN"],"confirmation":"IZBRIŠI VSE FIKTIVNE PODATKE"}
req(path,403,"POST",body)
req(path,403,"POST",{**body,"token":"f"*64},csrf=True)
req(path,403,"POST",{**body,"confirmation":"no"},csrf=True)
req(f"/api/v1/organizations/{uuid4()}/administration/synthetic-reset",403,"POST",body,csrf=True)
assert req(path)==cfg
req(path,204,"POST",body,csrf=True)
after=req(path)
assert after["used"] and not any(after["counts"].values()),after
req(path,409,"POST",body,csrf=True)
assert req("/api/v1/auth/me")["username"]==owner["username"]
assert req("/api/v1/auth/me")["organizations"][0]["id"]==owner["organizations"][0]["id"]
assert req(api)["tax_number"]==req(api)["iban"]==""
assert req(api+"/partners")==req(api+"/products")==[]
assert req(api+"/administration/test-invoices/backups")==[]
assert Decimal(req(api+"/reports/annual")["totals"]["invoiced"])==0
assert len(req(api+"/invoice-settings/vat-rates")["rates"])==4
print("One-time fictional cleanup passed: authorization, irreversible business deletion, preserved identity, no archive and reuse rejected.")
