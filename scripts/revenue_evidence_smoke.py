"""Authenticated reconciliation checks. No real invoice or filing data."""
from uuid import uuid4


def verify_revenue_evidence(req, api, other_org):
    root = api + "/tax/annual-review/2023"
    other = f"/api/v1/organizations/{other_org}/tax/annual-review/2023"
    sources = root + "/revenue-candidates"
    assert req(sources)["rows"] == [] and not req(sources)["hasNext"]
    # This same broad smoke session issues TEST invoices in 2026/27 in one CI mode.
    for year in (2026, 2027):
        assert req(api + f"/tax/annual-review/{year}/revenue-candidates")["rows"] == []
    req(other + "/revenue-candidates", 403)
    req(sources + "?page=-1", 400)
    root_input = {
        "schemaVersion": 1, "periodStart": "2023-01-01", "periodEnd": "2023-12-31",
        "regime": "NORMIRANI", "insurance": "PART_TIME", "accountingRevenue": "100.25",
        "revenueSource": "Synthetic working papers", "adjustment": None, "adjustmentSource": "",
        "advancesAssessed": "0", "advancesPaid": "0", "contributionsRecorded": "0",
        "reconciliationSource": "Synthetic contribution summary",
        "disclosure": {"choice":"NONE","source":"Synthetic no-declaration review","entries":[]},
    }
    external = {"kind": "EXTERNAL", "reference": "EXT-101", "amount": "125.25", "note": "Revenue outside MyBiz"}
    offset = {"kind": "EXTERNAL", "reference": "EXT-102", "amount": "-25", "note": "Reversal per accounting evidence"}

    def new():
        return root + "/revisions/" + str(uuid4())

    def payload(version, reviewed, items, amount="100.25"):
        return {"expectedRevision": version, "reviewed": reviewed,
                "inputs": {**root_input, "accountingRevenue": amount, "revenueItems": items}}

    req(new(), 403, "PUT", payload(0,False,[external,offset]))
    for items in ([{**external, "amount": "1.001"}], [{**external, "note": "  "}], [{**external, "reference": ""}],
                  [external,{**external, "reference": "ext-101"}], [{**external, "amount": "-0.00"}],
                  [{"kind":"ISSUED_INVOICE", "invoiceId": str(uuid4()), "amount": "100.25"}], [None]):
        req(new(),400,"PUT",payload(0,False,items),csrf=True)
    req(new(),422,"PUT",payload(0,True,[external,offset],"100.24"),csrf=True)
    draft = req(new(),200,"PUT",payload(0,False,[external,offset],"100.24"),csrf=True)
    assert draft["evidenceTotal"] == "100.25" and "REVENUE_ITEMS_MISMATCH" in draft["reviewBlockers"]
    key = new()
    reviewed = req(key,200,"PUT",payload(1,True,[external,offset]),csrf=True)
    assert reviewed["status"] == "INPUTS_REVIEWED" and not reviewed["filingAvailable"]
    assert reviewed["evidenceTotal"] == "100.25" and reviewed["inputs"]["revenueItems"][1]["amount"] == "-25.00"
    assert req(key,200,"PUT",payload(1,True,[external,{**offset,"amount":"-25.0"}]),csrf=True) == reviewed
    branch = req(new(),200,"PUT",payload(2,False,[external],"125.25"),csrf=True)
    assert branch["revision"] == 3 and branch["evidenceTotal"] == "125.25"
    assert req(root+"?revision=2")["evidenceTotal"] == "100.25"
    print("Revenue evidence passed: external sources, negative cents, exact review balance, TEST exclusion, and immutable snapshots")
