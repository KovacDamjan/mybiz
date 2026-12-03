"""Authenticated report and CSV checks for the disposable database."""
import csv
import io
import urllib.error
import urllib.request
from uuid import uuid4


def verify_annual_report(req, http, base, api, other_org, buyer):
    root = api + "/reports/annual"
    other = f"/api/v1/organizations/{other_org}/reports/annual"

    def new():
        return str(uuid4())

    supplier, category = new(), new()
    req(api + "/partners/" + supplier, 200, "PUT", {"name": "Report supplier", "country": "SI",
        "kind": "SUPPLIER", "paymentDays": 10, "discount": "0", "active": True}, csrf=True)
    req(api + "/expenses/categories/" + category, 200, "PUT",
        {"name": "Report category", "version": 0, "active": True}, csrf=True)

    def expense(day, amount):
        path = api + "/expenses/" + new()
        req(path, 200, "PUT", {"version": 0, "supplierId": supplier, "categoryId": category,
            "description": "Internal report fixture", "documentDate": day, "grossAmount": amount,
            "currency": "EUR"}, csrf=True)
        return path

    expense("2024-12-31", "24.33")
    expense("2025-01-01", "30.12")
    expense("2025-02-01", "10.03")
    old = expense("2025-02-01", "13.75")
    req(old + "/archive", 200, "PUT", {"version": 1}, csrf=True)
    expense("2026-01-01", "1.25")

    def record(day, amount):
        path = api + "/finance/receipts/" + new()
        req(path, 200, "PUT", {"mode": "OFFICIAL", "partnerId": buyer, "paidOn": day,
            "currency": "EUR", "amount": amount, "note": "Unallocated test input for official report",
            "allocations": []}, csrf=True)
        return path

    record("2024-12-31", "10.11")
    record("2025-01-01", "22.39")
    record("2025-02-01", "0.61")
    old = record("2025-02-21", "93")
    req(old + "/void", 200, "PUT", {"reason": "Synthetic correction"}, csrf=True)
    record("2026-01-01", "7.89")

    def sums(i="0.00",r="0.00",e="0.00"):
        return {"invoiced": i, "received": r, "recordedExpenses": e}

    actual = req(root + "?year=2025")
    assert actual["year"] == 2025 and actual["currency"] == "EUR"
    assert actual["totals"] == sums(r="23.00", e="40.15"), actual
    assert [m["month"] for m in actual["months"]] == list(range(1,13))
    assert actual["months"][0]["amounts"] == sums(r="22.39", e="30.12")
    assert actual["months"][1]["amounts"] == sums(r="0.61", e="10.03")
    assert actual["months"][11]["amounts"] == sums()
    assert req(root + "?year=2024")["months"][-1]["amounts"] == sums(r="10.11", e="24.33")
    assert req(root + "?year=2026")["months"][0]["amounts"] == sums(r="7.89", e="1.25")
    assert req(root + "?year=1900")["totals"] == sums()
    assert req(root + "?year=2026")["totals"]["invoiced"] == "0.00"  # TEST issues/drafts cannot contribute.
    req(other + "?year=2025", 403)
    req(other + "/csv?year=2025", 403)
    req(root + "?year=10000", 400)
    req(root + "?year=1899", 400)
    req(root + "/csv?year=2025&locale=unknown", 400)
    try:
        urllib.request.urlopen(base + root + "?year=2025", timeout=10)
        raise AssertionError("Anonymous report unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    for language, separator, label, paid, expense_total in [
        ("sl", ";", "Skupaj", "23,00", "40,15"), ("en", ",", "Total", "23.00", "40.15")
    ]:
        with http.open(base + root + "/csv?year=2025&locale=" + language, timeout=10) as result:
            assert result.headers.get_content_type() == "text/csv"
            assert "no-store" in result.headers["Cache-Control"]
            assert result.headers["Content-Disposition"] == f'attachment; filename="mybiz-2025-business-{language}.csv"'
            table = list(csv.reader(io.StringIO(result.read().decode("utf-8-sig")), delimiter=separator))
            assert len(table) == 14 and len(table[0]) == 4 and table[-1][0] == label
            assert table[1][0] == "2025-01" and table[-2][0] == "2025-12"
            assert table[-1][2:] == [paid, expense_total], table
    print("Annual report passed: separate year/month dates, exact totals, TEST/archive/void exclusions, authentication, and localized CSV")
