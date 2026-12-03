"""Authenticated fixed asset checks. Run only on a disposable DB."""
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4


def verify_assets(req, api, other_org, expense_id):
    root = api + "/assets"
    other = f"/api/v1/organizations/{other_org}/assets"

    def new():
        return str(uuid4())

    asset = new()
    path = root + "/" + asset
    sample = {
        "description": "Smoke workstation", "occurredOn": "2026-01-03",
        "documentReference": "SUP-011", "amount": "1020.21", "expenseId": expense_id,
        "note": "Recorded commercial asset",
    }
    req(path, 403, "PUT", sample)
    req(other, 403)
    req(other + "/expense-options", 403)
    req(other + "/" + asset, 403)
    req(root + "?page=-1", 400)
    assert expense_id in {e["id"] for e in req(root + "/expense-options?q=SUP-011") if e["archived"]}
    for invalid in [{"amount": "0"}, {"amount": "1.001"}, {"amount": "1E+50"},
                    {"expenseId": new()}, {"occurredOn": "9999-12-30"}, {"documentReference": ""}]:
        req(path, 400, "PUT", {**sample, **invalid}, csrf=True)

    def acquisition(_):
        return req(path, 200, "PUT", sample, csrf=True)

    with ThreadPoolExecutor(max_workers=4) as threads:
        registered = list(threads.map(acquisition, range(5)))
    saved = registered[0]
    assert all(r == saved for r in registered)
    assert saved["total_cost"] == "1020.21" and saved["version"] == 1 and saved["status"] == "ACTIVE"
    assert saved["movements"][0]["expense_id"] == expense_id
    req(path, 409, "PUT", {**sample, "description": "Changed retry"}, csrf=True)
    acquired_number = int(saved["register_number"])
    assert [r["id"] for r in req(root + "?q=" + str(acquired_number))["rows"]] == [asset]

    def another(i):
        return req(root + "/" + new(), 200, "PUT",
                   {**sample, "expenseId": None, "description": f"Parallel sample {i}"}, csrf=True)

    with ThreadPoolExecutor(max_workers=3) as threads:
        parallel = list(threads.map(another, range(4)))
    assert sorted(int(r["register_number"]) for r in parallel) == list(range(acquired_number+1, acquired_number+5))

    increase = {"version": 1, "kind": "INCREASE", "occurredOn": "2026-01-04",
                "documentReference": "VALUE-002", "amount": "50.10", "note": "New component"}
    moves = path + "/movements/"
    key = moves + new()
    req(key, 403, "PUT", increase)
    req(key, 400, "PUT", {**increase, "occurredOn": "2026-01-02"}, csrf=True)
    req(key, 400, "PUT", {**increase, "amount": "9999999999999999999999.99"}, csrf=True)
    req(moves + asset, 400, "PUT", increase, csrf=True)
    upgraded = req(key, 200, "PUT", increase, csrf=True)
    assert upgraded["total_cost"] == "1070.31" and upgraded["version"] == 2
    assert req(key, 200, "PUT", {**increase, "amount": "50.1"}, csrf=True) == upgraded
    req(key, 409, "PUT", {**increase, "amount": "50.12"}, csrf=True)
    req(moves + new(), 409, "PUT", increase, csrf=True)
    assert [r["id"] for r in req(root + "?q=value-002&status=ACTIVE")["rows"]] == [asset]

    disposed = {"version": 2, "kind": "DISPOSAL", "occurredOn": "2026-01-04",
                "documentReference": "SALE-3", "note": "Sold"}
    loss = moves + new()
    req(loss, 400, "PUT", {**disposed, "expenseId": expense_id}, csrf=True)
    req(loss, 400, "PUT", {**disposed, "amount": "1"}, csrf=True)
    final = req(loss, 200, "PUT", disposed, csrf=True)
    assert final["status"] == "DISPOSED" and final["version"] == 3 and final["total_cost"] == "1070.31"
    assert req(root + "?q=workstation&status=ACTIVE")["rows"] == []
    assert [r["id"] for r in req(root + "?q=workstation&status=DISPOSED")["rows"]] == [asset]
    req(moves + new(), 409, "PUT", {**increase, "version": 3}, csrf=True)

    void = {"version": 3, "kind": "VOID", "occurredOn": "2026-01-04", "note": "Mistaken asset"}
    reverse = moves + new()
    req(reverse, 400, "PUT", {**void, "note": ""}, csrf=True)
    corrected = req(reverse, 200, "PUT", void, csrf=True)
    assert corrected["status"] == "VOIDED" and corrected["version"] == 4
    assert [m["kind"] for m in corrected["movements"]] == ["ACQUISITION", "INCREASE", "DISPOSAL", "VOID"]
    assert req(path) == corrected and req(reverse, 200, "PUT", void, csrf=True) == corrected
    req(moves + new(), 409, "PUT", {**void, "version": 4}, csrf=True)
    assert len(req(root + "?q=workstation&status=VOIDED")["rows"]) == 1
    print("Fixed assets passed: exact cost and ledger, archive links, concurrent numbering and retries, chronology, filtered status, tenant and CSRF guards")
