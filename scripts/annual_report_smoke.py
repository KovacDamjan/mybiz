"""Authenticated report and CSV checks for the disposable database."""
from concurrent.futures import ThreadPoolExecutor
import csv
import io
import xml.etree.ElementTree as ET
import zipfile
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
    for path, code in [(other + "/xlsx?year=2025", 403), (root + "/xlsx?year=1899", 400),
                       (root + "/xlsx?year=2025&locale=unknown", 400)]:
        req(path, code)
    try:
        urllib.request.urlopen(base + root + "/xlsx?year=2025", timeout=10)
        raise AssertionError("Anonymous XLSX unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    for language, sheet_name, heading, label in [
        ("sl", "Letni pregled", "Izdani računi EUR", "Skupaj"),
        ("en", "Annual overview", "Booked invoices EUR", "Total"),
    ]:
        with http.open(base + root + "/xlsx?year=2025&locale=" + language, timeout=10) as result:
            assert result.headers.get_content_type() == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            assert result.headers["Cache-Control"] == "no-store"
            assert result.headers["X-Content-Type-Options"] == "nosniff"
            assert result.headers["Content-Disposition"] == f'attachment; filename="mybiz-2025-business-{language}.xlsx"'
            workbook = result.read()
        ns = {"s": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
        with zipfile.ZipFile(io.BytesIO(workbook)) as pack:
            assert set(pack.namelist()) == {"[Content_Types].xml", "_rels/.rels",
                "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml"}
            assert pack.testzip() is None
            internal = ET.fromstring(pack.read("xl/workbook.xml"))
            assert internal.find(".//s:sheet", ns).get("name") == sheet_name
            sheet = ET.fromstring(pack.read("xl/worksheets/sheet1.xml"))
            assert not sheet.findall(".//s:f", ns) and not sheet.findall(".//s:hyperlink", ns)
            cells = {c.get("r"): c for c in sheet.findall(".//s:c", ns)}
            for coordinate, expected in {"B1": heading, "A2": "2025-01", "A13": "2025-12", "A14": label}.items():
                assert cells[coordinate].get("t") == "inlineStr"
                assert cells[coordinate].find("s:is/s:t", ns).text == expected
            for coordinate, expected in {"B2": "0.00", "C2": "22.39", "D2": "30.12", "C3":"0.61",
                                        "D3":"10.03", "B14":"0.00", "C14":"23.00", "D14":"40.15"}.items():
                assert cells[coordinate].get("t") == "n" and cells[coordinate].find("s:v", ns).text == expected
            assert "DDD-DDD" in cells["A16"].find("s:is/s:t", ns).text
        try:
            from openpyxl import load_workbook
        except ImportError:
            pass  # The independent package/worksheet assertions above run without a test dependency.
        else:
            book = load_workbook(io.BytesIO(workbook))
            tab = book[sheet_name]
            assert tab.freeze_panes == "A2" and tab["C14"].number_format == "#,##0.00"
            assert tab["D14"].value == 40.15 and tab["B14"].data_type == "n"
            book.close()
    target = root + "/targets/2025"
    untouched = root + "/targets/2024"
    assert req(target) == {"year": 2025, "revision": 0, "amount": None}
    req(other + "/targets/2025", 403)
    req(other + "/targets/2025", 403, "PUT", {"expectedRevision": 0, "amount": "5.00"}, csrf=True)
    req(target, 403, "PUT", {"expectedRevision": 0, "amount": "5.00"})
    for bad_amount in ("1e2", "1.001", "-0.01", "1,20", "1000000000000", 1, None):
        req(target, 400, "PUT", {"expectedRevision": 0, "amount": bad_amount}, csrf=True)
    req(target, 400, "PUT", {"expectedRevision": 0}, csrf=True)
    req(target, 400, "PUT", {"expectedRevision": "0", "amount": "5.00"}, csrf=True)
    req(root + "/targets/1899", 400)
    try:
        urllib.request.urlopen(base + target, timeout=10)
        raise AssertionError("Anonymous target read unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code

    def write_target(version, value):
        return req(target, (200, 409), "PUT", {"expectedRevision": version, "amount": value}, csrf=True)

    for version in (0, 1):
        with ThreadPoolExecutor(max_workers=2) as pool:
            outcomes = list(pool.map(lambda value: write_target(version, value), ("123.45", "8.90")))
        winners = [value for value in outcomes if value is not None]
        assert len(winners) == 1 and winners[0]["revision"] == version + 1, outcomes
        assert req(target) == winners[0] and winners[0]["amount"] in ("123.45", "8.90")
    assert write_target(1, None) is None
    assert write_target(2, None) == {"year": 2025, "revision": 3, "amount": None}
    assert write_target(0, "40.00") is None
    assert write_target(3, "0") == {"year": 2025, "revision": 4, "amount": "0.00"}
    assert req(untouched) == {"year": 2024, "revision": 0, "amount": None}
    with http.open(base + target, timeout=10) as result:
        assert "no-store" in result.headers["Cache-Control"]
    assert req(root + "?year=2025") == actual
    print("Annual report passed: separate dates, exact totals, exclusions, authentication, localized CSV and numeric formula-free XLSX")
    print("Annual invoice target passed: separate years, exact cents, atomic revisions, explicit clear, CSRF, access and unchanged report")
