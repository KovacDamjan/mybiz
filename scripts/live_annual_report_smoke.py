"""Verify real issued invoices in the annual business and FURS views."""
from decimal import Decimal
from uuid import uuid4


def verify_live_annual_report(req, api, year, month, exempt_book, standard_book):
    exempt, standard = req(exempt_book), req(standard_book)
    exempt_id, standard_id = [path.rsplit("/", 1)[-1] for path in (exempt_book, standard_book)]
    ids = {exempt_id, standard_id}
    root = api + "/reports/annual"
    all_rows = req(root + f"/issued?year={year}")
    entries = {item["id"]: item for item in all_rows["rows"]}
    assert ids <= entries.keys(), entries
    for ident, detail in ((exempt_id, exempt), (standard_id, standard)):
        entry = entries[ident]
        assert entry["reference"] == detail["reference"] and entry["issuedOn"] == detail["issuedOn"], entry
        assert entry["buyer"] == detail["buyer"]["name"] and entry["grossTotal"] == detail["total"], entry
    assert req(root + f"/issued?year={year}&page=1") == {"rows": [], "hasNext": False}
    req(root + f"/issued?year={year}&page=-1", 400)
    other = f"/api/v1/organizations/{uuid4()}/reports/annual"
    req(other + f"/issued?year={year}", 403)
    report = req(root + f"?year={year}")
    gross = sum(Decimal(row["grossTotal"]) for row in entries.values())
    assert Decimal(report["totals"]["invoiced"]) == gross
    assert Decimal(report["months"][month-1]["amounts"]["invoiced"]) == gross
    assert not all_rows["hasNext"] and all("TEST" not in row["reference"] for row in entries.values())
    for delta in (-1, 1):
        previous = req(root + f"/issued?year={year+delta}")
        assert ids.isdisjoint(row["id"] for row in previous["rows"])
    tax_root = api + f"/tax/annual-review/{year}/revenue-candidates"
    for ident, detail in ((exempt_id, exempt), (standard_id, standard)):
        rows = req(tax_root + "?q=" + detail["reference"])["rows"]
        item = next(row for row in rows if row["id"] == ident)
        assert item["amount"] == (detail.get("netTotal") or detail["total"]), item
    tax_report = api + f"/tax/annual-review/{year}"
    bounds = f"?from={year}-01-01&through={year}-12-31"
    suggestion = req(tax_report + "/revenue-suggestion" + bounds)
    expected = {ident: detail["netTotal"] for ident, detail in ((exempt_id, exempt), (standard_id, standard))
                if (detail.get("serviceStartOn") or detail["serviceOn"]).startswith(str(year))}
    selected = {row["id"]: row["amount"] for row in suggestion["rows"]}
    assert not suggestion["hasNext"] and {ident: amount for ident, amount in selected.items() if ident in ids} == expected, suggestion
    # Compare against full-year results: if service started on another day,
    # filtering to the date of issue must not silently include the full amount.
    today = standard["issuedOn"]
    narrow = req(tax_report + f"/revenue-suggestion?from={today}&through={today}")
    assert ids.isdisjoint(row["id"] for row in narrow["rows"]), narrow
    req(tax_report + f"/revenue-suggestion?from={year-1}-12-31&through={today}", 400)
    req(f"/api/v1/organizations/{uuid4()}/tax/annual-review/{year}/revenue-suggestion" + bounds, 403)
    assert Decimal(standard["total"]) > Decimal(standard["netTotal"])
    print("Annual report verified: after issue, both real invoice types in correct year; gross for business, net for tax evidence; no drafts or tests.")
