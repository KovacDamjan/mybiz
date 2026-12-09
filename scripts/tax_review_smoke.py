"""Authenticated annual tax-input review checks, using a disposable DB."""
from concurrent.futures import ThreadPoolExecutor
import urllib.error
import urllib.request
from uuid import uuid4


def verify_tax_review(req, base, api, other_org):
    root = api + "/tax/annual-review/2025"
    revisions = root + "/revisions/"
    expected = {"schemaVersion": 1, "periodStart": "2025-01-01", "periodEnd": "2025-12-31",
                "regime": "NORMIRANI", "insurance": "PART_TIME",
                "accountingRevenue": "14400.01", "revenueSource": "Synthetic approved revenue summary",
                "adjustment": "-10.05", "adjustmentSource": "Synthetic adjustment memo",
                "advancesAssessed": "30.01", "advancesPaid": "29.98", "contributionsRecorded": "0",
                "reconciliationSource": "Synthetic eKartica and contribution check",
                "disclosure": {"choice":"NONE", "source":"Synthetic records reviewed", "entries":[]}}

    def new():
        return revisions + str(uuid4())

    empty = req(root)
    assert empty["revision"] == 0 and not empty["filingAvailable"]
    assert empty["inputs"]["accountingRevenue"] is None and empty["inputs"]["regime"] == "UNCONFIRMED"
    assert empty["inputs"]["periodStart"] == "2025-01-01"
    assert set(empty["reviewBlockers"]) == {"NORMIRANI_REQUIRED", "PART_TIME_REQUIRED",
                                           "REVENUE_AND_SOURCE_REQUIRED", "RECONCILIATION_REQUIRED", "DISCLOSURE_REQUIRED"}
    assert req(root + "/history")["items"] == []
    req(root + "?revision=0", 400)
    req(root + "?revision=1", 404)
    req(api + "/tax/annual-review/10000", 400)
    req(root + "/history?before=0", 400)
    req(root + "/csv", 404)
    req(root + "/xml", 404)
    absent = f"/api/v1/organizations/{other_org}/tax/annual-review/2025"
    req(absent, 403)
    req(absent + "/history", 403)
    try:
        urllib.request.urlopen(base + root, timeout=10)
        raise AssertionError("Anonymous annual tax data access")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code

    full = {"expectedRevision": 0, "reviewed": True, "inputs": expected}
    req(new(), 403, "PUT", full)
    req(absent + "/revisions/" + str(uuid4()), 403, "PUT", full, csrf=True)
    for malformed in [{"schemaVersion": 2}, {"accountingRevenue": "1.001"}, {"advancesPaid": "-0.01"},
                      {"advancesAssessed": "1E+9"}, {"periodStart": "2024-12-31"}, {"periodEnd": "2025-01-00"},
                      {"revenueSource": " " + "x" * 401}, {"reconciliationSource": "test\x00"}]:
        req(new(), 400, "PUT", {**full, "inputs": {**expected, **malformed}}, csrf=True)

    for missing in [{"periodStart": "2025-02-01"}, {"regime": "OTHER"}, {"insurance": "OTHER_OR_CHANGED"},
                    {"revenueSource": ""}, {"adjustmentSource": ""}, {"advancesAssessed": None},
                    {"disclosure": None}, {"disclosure":{"choice":"NONE","source":""}},
                    {"disclosure":{"choice":"DECLARED","entries":[]}}]:
        req(new(), 422, "PUT", {**full, "inputs": {**expected, **missing}}, csrf=True)

    # The annual review must not force entry of investor/owner bookkeeping amounts.
    simple_root = api+"/tax/annual-review/2030"
    simple = {**expected,"periodStart":"2030-01-01","periodEnd":"2030-12-31",
              "advancesAssessed":"0","advancesPaid":None,"contributionsRecorded":None,"reconciliationSource":""}
    simple_review = req(simple_root+"/revisions/"+str(uuid4()),200,"PUT",
                        {"expectedRevision":0,"reviewed":True,"inputs":simple},csrf=True)
    assert simple_review["status"]=="INPUTS_REVIEWED" and not simple_review["filingAvailable"]
    assert simple_review["inputs"]["advancesPaid"] is None and simple_review["inputs"]["contributionsRecorded"] is None
    assert simple_review["inputs"]["advancesAssessed"]=="0.00"
    print("Simplified annual settlement verified: assessed advance required; bookkeeping may remain blank.")

    first = {"name":"Vzorčna oseba Čebela", "taxId":"10000001", "kind":"A", "amount":"0.10", "source":"Synthetic ledger A"}
    second = {"name":"Vzorčna oseba Žolna", "taxId":"10000002", "kind":"B", "amount":"0.20", "source":"Synthetic ledger B"}
    third = {"name":"Vzorčni delodajalec", "taxId":"10000003", "kind":"C", "amount":"100.01", "source":"Synthetic ledger C"}
    def disclosed(entries, choice="DECLARED"):
        return {**full, "inputs": {**expected, "disclosure":{"choice":choice,"entries":entries}}}
    for rows in ([first, first], [{**first,"taxId":"SI10000001"}], [{**first,"kind":"D"}],
                 [{**first,"kind":None}], [{**first,"amount":"-0.01"}], [{**first,"amount":"1.001"}],
                 [{**first,"amount":"0"}], [{**first,"source":" "}], [{**first,"name":"X\nY"}], [None]):
        req(new(), 400, "PUT", disclosed(rows), csrf=True)
    req(new(), 400, "PUT", disclosed([first], "NONE"), csrf=True)
    assert req(root)["revision"] == 0
    partial = {"expectedRevision": 0, "reviewed": False, "inputs": {
        **expected, "periodStart": "2025-02-01", "accountingRevenue": None}}
    key = new()

    def retry(_):
        return req(key, 200, "PUT", partial, csrf=True)

    with ThreadPoolExecutor(max_workers=4) as threads:
        saved = list(threads.map(retry, range(5)))
    draft = saved[0]
    assert all(r == draft for r in saved)
    assert draft["revision"] == 1 and draft["status"] == "DRAFT" and not draft["filingAvailable"]
    assert set(draft["reviewBlockers"]) == {"REGULAR_YEAR_REQUIRED", "REVENUE_AND_SOURCE_REQUIRED"}
    req(key, 409, "PUT", {**partial, "inputs": {**partial["inputs"], "accountingRevenue": "1"}}, csrf=True,
        expected_error_headers={"Cache-Control": "no-store", "X-MyBiz-Review-Conflict": "REQUEST_ID_REUSED"})
    req(new(), 409, "PUT", full, csrf=True,
        expected_error_headers={"Cache-Control": "no-store", "X-MyBiz-Review-Conflict": "STALE_REVISION"})
    complete = {**disclosed([first,second,third]), "expectedRevision": 1}
    review_key = new()
    reviewed = req(review_key, 200, "PUT", complete, csrf=True)
    assert reviewed["revision"] == 2 and reviewed["status"] == "INPUTS_REVIEWED" and not reviewed["filingAvailable"]
    assert reviewed["disclosureTotals"] == {"a":"0.10","b":"0.20","c":"100.01","total":"100.31"}
    assert reviewed["inputs"]["accountingRevenue"] == "14400.01"
    assert reviewed["reviewBlockers"] == [] and reviewed["inputs"]["contributionsRecorded"] == "0.00"
    assert reviewed["inputs"]["adjustment"] == "-10.05" and reviewed["inputs"]["advancesPaid"] == "29.98"
    assert req(root + "?revision=1") == draft
    assert req(root) == reviewed
    assert req(review_key, 200, "PUT", {**complete, "inputs": {**complete["inputs"], "contributionsRecorded": "0.0"}}, csrf=True) == reviewed

    # Later edits produce a new DRAFT without altering the previously reviewed snapshot.
    next_draft = req(new(), 200, "PUT", {**complete, "expectedRevision": 2, "reviewed": False,
        "inputs": {**expected, "revenueSource": "Revised source"}}, csrf=True)
    assert next_draft["disclosureTotals"]["total"] == "0.00"
    assert next_draft["revision"] == 3 and next_draft["status"] == "DRAFT"
    assert req(root + "?revision=2") == reviewed
    assert [row["revision"] for row in req(root + "/history")["items"]] == [3, 2, 1]
    assert [row["revision"] for row in req(root + "/history?before=2")["items"]] == [1]
    assert req(api + "/tax/annual-review/2024")["revision"] == 0
    # Keep the older fixture intact for the append-only DB check. Directional
    # evidence gets its own year and never fabricates gross amounts from the net.
    assert reviewed["inputs"].get("directionalAdjustment") is None
    directions = {"decreases":"10.25","increases":"0.20","source":"Synthetic separately reviewed evidence"}
    direction_root=api+"/tax/annual-review/2022"
    def direction_key():
        return direction_root+"/revisions/"+str(uuid4())
    def directional(values, version, reviewed=True, **extra):
        return {"expectedRevision":version,"reviewed":reviewed,
                "inputs":{**expected,"periodStart":"2022-01-01","periodEnd":"2022-12-31",
                          **extra,"directionalAdjustment":values}}
    for field, malformed in [("decreases","-0.01"),("increases","0.001"),("decreases","1e2"),("source","x"*401)]:
        req(direction_key(),400,"PUT",directional({**directions,field:malformed},0),csrf=True)
    incomplete={**directions,"increases":None}
    req(direction_key(),422,"PUT",directional(incomplete,0),csrf=True)
    req(direction_key(),422,"PUT",directional({**directions,"source":" "},0),csrf=True)
    req(direction_key(),422,"PUT",directional({**directions,"increases":"0.21"},0),csrf=True)
    saved_incomplete=req(direction_key(),200,"PUT",directional(incomplete,0,False),csrf=True)
    assert saved_incomplete["reviewBlockers"] == ["DIRECTIONAL_ADJUSTMENT_INCOMPLETE"]
    assert saved_incomplete["inputs"]["directionalAdjustment"] == incomplete
    mismatch=req(direction_key(),200,"PUT",directional({**directions,"increases":"0.21"},1,False),csrf=True)
    assert mismatch["reviewBlockers"] == ["DIRECTIONAL_ADJUSTMENT_CONFLICT"]
    key=direction_key()
    separated=req(key,200,"PUT",directional(directions,2),csrf=True)
    assert separated["reviewBlockers"] == [] and not separated["filingAvailable"]
    assert separated["inputs"]["directionalAdjustment"] == directions
    assert req(key,200,"PUT",directional({**directions,"increases":"0.2"},2),csrf=True)==separated
    equal={**directions,"decreases":"0.30","increases":"0.3"}
    offset=req(direction_key(),200,"PUT",directional(equal,3,adjustment="0"),csrf=True)
    assert offset["inputs"]["directionalAdjustment"] == {**equal,"increases":"0.30"}
    assert not offset["filingAvailable"] and offset["reviewBlockers"] == []
    both_zero=req(direction_key(),200,"PUT",directional({**directions,"decreases":"0","increases":"0.0"},4,adjustment=None),csrf=True)
    assert both_zero["inputs"]["directionalAdjustment"] == {**directions,"decreases":"0.00","increases":"0.00"}
    assert req(root+"?revision=2")==reviewed and req(direction_root+"?revision=3")==separated
    req(direction_root+"/xml",404)

    # Period-specific assessed evidence is optional for older internal reviews.
    # It never inherits dates or a source from generic payment reconciliation.
    original_legacy = req(root + "?revision=2")
    assert original_legacy["inputs"].get("advanceEvidence") is None
    own = api + "/tax/annual-review/2021"
    def advance_case(evidence, version=0, review=True, **extra):
        return {"expectedRevision":version,"reviewed":review,
                "inputs":{**expected,"periodStart":"2021-01-01","periodEnd":"2021-12-31",
                          "advancesAssessed":"0","advancesPaid":"12.50","advanceEvidence":evidence,**extra}}
    advance = {"periodStart":"2021-01-01","periodEnd":"2021-12-31","source":"Synthetic assessment summary"}
    for malformed in ({"periodStart":"2020-12-31"},
                      {"periodStart":"2021-02-01","periodEnd":"2021-01-31"},{"source":"x"*401}):
        req(own+"/revisions/"+str(uuid4()),400,"PUT",advance_case({**advance,**malformed}),csrf=True)
    incomplete = {**advance,"source":" "}
    req(own+"/revisions/"+str(uuid4()),422,"PUT",advance_case(incomplete),csrf=True)
    req(own+"/revisions/"+str(uuid4()),422,"PUT",advance_case(advance,advancesAssessed=None),csrf=True)
    mismatch = {**advance,"periodEnd":"2021-11-30"}
    req(own+"/revisions/"+str(uuid4()),422,"PUT",advance_case(mismatch),csrf=True)
    saved_partial = req(own+"/revisions/"+str(uuid4()),200,"PUT",advance_case(mismatch,review=False),csrf=True)
    assert saved_partial["reviewBlockers"] == ["ASSESSED_EVIDENCE_PERIOD_MISMATCH"]
    saved_final = req(own+"/revisions/"+str(uuid4()),200,"PUT",advance_case(advance,version=1),csrf=True)
    assert saved_final["inputs"]["advanceEvidence"] == advance and saved_final["reviewBlockers"] == []
    assert saved_final["inputs"]["advancesAssessed"] == "0.00" and saved_final["inputs"]["advancesPaid"] == "12.50"
    assert saved_final["status"] == "INPUTS_REVIEWED" and not saved_final["filingAvailable"]
    assert req(own+"?revision=1") == saved_partial and req(root+"?revision=2") == original_legacy
    assert saved_final["inputs"].get("initialAdvanceEstimate") is None
    estimate={"amount":"50.10","source":"Synthetic DD-IPDO reference"}
    for invalid in ({"amount":"-0.01"},{"amount":"5.001"},{"amount":None},{"source":" "},{"source":"z"*401}):
        req(own+"/revisions/"+str(uuid4()),400,"PUT",
            advance_case(advance,version=2,initialAdvanceEstimate={**estimate,**invalid}),csrf=True)
    req(own+"/revisions/"+str(uuid4()),422,"PUT",
        advance_case(advance,version=2,advancesAssessed=None,initialAdvanceEstimate=estimate),csrf=True)
    with_estimate=req(own+"/revisions/"+str(uuid4()),200,"PUT",
        advance_case(advance,version=2,initialAdvanceEstimate=estimate),csrf=True)
    assert with_estimate["inputs"]["initialAdvanceEstimate"] == estimate
    assert with_estimate["inputs"]["advancesAssessed"] == "0.00" and with_estimate["inputs"]["advancesPaid"] == "12.50"
    assert with_estimate["status"] == "INPUTS_REVIEWED" and not with_estimate["filingAvailable"]
    zero_estimate=req(own+"/revisions/"+str(uuid4()),200,"PUT",
        advance_case(advance,version=3,initialAdvanceEstimate={**estimate,"amount":"0"}),csrf=True)
    assert zero_estimate["inputs"]["initialAdvanceEstimate"]["amount"] == "0.00"
    removed=req(own+"/revisions/"+str(uuid4()),200,"PUT",
        advance_case(advance,version=4,initialAdvanceEstimate=None),csrf=True)
    assert removed["inputs"]["initialAdvanceEstimate"] is None
    assert req(own+"?revision=3") == with_estimate and req(own+"?revision=2") == saved_final
    req(own+"/xml",404)
    print("Annual tax review: verified scopes, Annex 16, exact independent directions, legacy net, immutable revisions and no filing")
