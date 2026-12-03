"""Prove the app timer generates just one draft. Run on a disposable DB only."""
import http.cookiejar
import json
import os
import time
import urllib.parse
import urllib.request
import uuid
from datetime import datetime
from zoneinfo import ZoneInfo

base = os.environ.get("MYBIZ_TEST_URL", "http://127.0.0.1:8088")
http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def req(path, method="GET", payload=None, protected=False, form=False):
    headers = {}
    if protected:
        csrf = req("/api/v1/auth/csrf")
        headers[csrf["headerName"]] = csrf["token"]
    body = None
    if payload is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
        body = (urllib.parse.urlencode(payload) if form else json.dumps(payload)).encode()
    with http.open(urllib.request.Request(base + path, data=body, headers=headers, method=method), timeout=10) as res:
        data = res.read()
        return json.loads(data) if data else None


req("/api/v1/auth/login", "POST", {"username": os.environ["MYBIZ_OWNER_USERNAME"],
    "password": os.environ["MYBIZ_OWNER_PASSWORD"]}, protected=True, form=True)
org = req("/api/v1/auth/me")["organizations"][0]["id"]
api = "/api/v1/organizations/" + org
partner_id, contract_id = str(uuid.uuid4()), str(uuid.uuid4())
req(api + "/partners/" + partner_id, "PUT", {"name": "Scheduler smoke customer", "country":"SI",
    "kind":"CUSTOMER","paymentDays":10,"discount":"0","active":True}, protected=True)
path = api + "/recurring-contracts/" + contract_id
day = datetime.now(ZoneInfo("Europe/Ljubljana")).date().isoformat()
template = {"version":0,"partnerId":partner_id,"title":"Scheduler smoke contract","invoiceDate":day,
    "dueDate":day,"intervalMonths":1,"active":False,"documentDiscount":"0",
    "lines":[{"description":"Timer generated service","unit":"ura","quantity":"1","price":"25","discount":"0"}]}
req(path,"PUT",template,protected=True)
time.sleep(2.2)
assert req(path+"/runs") == [], "Paused contract generated a draft"
req(path,"PUT",{**template,"version":1,"active":True},protected=True)
for _ in range(60):
    runs = req(path+"/runs")
    if runs:
        break
    time.sleep(0.25)
assert len(runs) == 1 and runs[0]["periodOn"] == day, runs
draft = req(api+"/invoice-drafts/"+runs[0]["draftId"])
assert draft["total"] == "25.00" and draft["lines"][0]["description"] == "Timer generated service"
assert not draft["test_issuance"] and not draft["service_date"]
time.sleep(2.2)
assert req(path+"/runs") == runs, "A later timer tick duplicated a period"
print("Recurring scheduler passed: paused contract ignored; active contract generated one draft without a manual call")
