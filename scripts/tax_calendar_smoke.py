"""Authenticated calendar checks using only synthetic registration data."""


def verify_tax_calendar(req, api, other_org):
    root = api + "/tax/calendar"
    other = f"/api/v1/organizations/{other_org}/tax/calendar"
    profile = root + "/profile"
    assert req(root)["profile"]["prsStart"] is None and req(root)["events"] == []
    req(root + "?year=2029", 400)
    req(other, 403)
    body = {"expectedRevision": 0, "prsStart": "2026-02-01", "advanceYear": 2026, "advanceCadence": "UNKNOWN", "confirmedPartTime": True}
    req(profile, 403, "PUT", body)
    req(other + "/profile", 403, "PUT", body, csrf=True)
    req(profile, 400, "PUT", {**body, "prsStart": "2099-01-01"}, csrf=True)
    req(profile, 400, "PUT", {**body, "confirmedPartTime": False}, csrf=True)
    saved = req(profile, 200, "PUT", body, csrf=True)
    assert saved["revision"] == 1 and req(profile, 200, "PUT", body, csrf=True) == saved
    req(profile, 409, "PUT", {**body, "advanceCadence": "MONTHLY"}, csrf=True)

    # A configured later first-year start cannot be substituted with January 1.
    from uuid import uuid4
    first_review = api + "/tax/annual-review/2026"
    review = req(first_review)
    assert review["calendarStart"] == "2026-02-01"
    assert "FIRST_YEAR_START_MISMATCH" in review["reviewBlockers"] and not review["filingAvailable"]
    assert req(api + "/tax/annual-review/2027")["calendarStart"] is None
    inputs = {**review["inputs"], "regime":"NORMIRANI", "insurance":"PART_TIME", "accountingRevenue":"0.00",
              "revenueSource":"Synthetic reviewed amounts", "advancesAssessed":"0.00", "advancesPaid":"0.00",
              "contributionsRecorded":"0.00", "reconciliationSource":"Synthetic confirmed amounts",
              "disclosure":{"choice":"NONE", "source":"Synthetic records", "entries":[]}}
    payload = {"expectedRevision":0, "reviewed":True}
    for start in ["2026-01-01", "2026-02-01"]:
        req(first_review + "/revisions/" + str(uuid4()), 422, "PUT",
            {**payload, "inputs":{**inputs, "periodStart":start}}, csrf=True)
    assert req(first_review)["revision"] == 0
    req(first_review + "/xml", 404)


    def events(year):
        return {r["task"]["key"]: r for r in req(root + "?year=" + str(year))["events"]}

    rows = events(2026)
    assert not any(key.startswith(("ADVANCE", "FILING")) for key in rows)
    assert "POPSV-2026-01" not in rows and "POPSV-2026-02" in rows
    assert rows["STARTUP-2026-02-01"]["task"]["dueDate"] == "2026-02-09"
    assert events(2027)["FILING-2026"]["task"]["dueDate"] == "2027-03-31"
    reason = {"profileRevision": 1, "status": "NOT_APPLICABLE"}
    conditional = root + "/2026/tasks/OPSV-2026-02"
    monthly = root + "/2026/tasks/CONTRIBUTIONS-2026-02"
    req(conditional, 403, "PUT", reason)
    req(monthly, 400, "PUT", reason, csrf=True)
    req(root + "/2026/tasks/POPSV-2026-02", 400, "PUT", {**reason, "status": "DONE"}, csrf=True)
    req(root + "/2027/tasks/OPSV-2026-02", 404, "PUT", reason, csrf=True)
    req(conditional, 200, "PUT", reason, csrf=True)
    assert events(2026)["OPSV-2026-02"]["localStatus"] == "NOT_APPLICABLE"
    assert events(2026)["OPSV-2026-02"]["overdue"] is False
    req(monthly, 200, "PUT", {**reason, "status": "DONE"}, csrf=True)
    assert events(2026)["CONTRIBUTIONS-2026-02"]["localStatus"] == "DONE"
    assert not events(2026)["CONTRIBUTIONS-2026-02"]["overdue"]
    req(monthly, 200, "PUT", {**reason, "status": "OPEN"}, csrf=True)
    assert events(2026)["CONTRIBUTIONS-2026-02"]["localStatus"] == "OPEN"
    assert req(profile, 200, "PUT", {**body, "expectedRevision":1,"advanceCadence":"MONTHLY"}, csrf=True)["revision"] == 2
    req(monthly, 409, "PUT", {**reason, "status":"DONE"}, csrf=True)
    assert events(2026)["ADVANCE_MONTH-2026-11"]["task"]["dueDate"] == "2026-12-21"
    assert events(2026)["OPSV-2026-07"]["task"]["dueDate"] == "2026-08-17"
    assert "ADVANCE_MONTH-2026-12" not in events(2027)
    req(profile, 200, "PUT", {**body, "expectedRevision":2,"advanceYear":2027,"advanceCadence":"QUARTERLY"}, csrf=True)
    assert "ADVANCE_MONTH-2026-11" in events(2026)
    assert events(2027)["ADVANCE_QUARTER-2026-Q4"]["task"]["dueDate"] == "2027-01-20"
    print("Tax calendar passed: owner-confirmed PRS profile, no pre-start obligations, statutory date fixtures, local status and version guards")
