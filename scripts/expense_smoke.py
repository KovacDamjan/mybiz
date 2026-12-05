"""Authenticated incoming expense checks, using synthetic data on a disposable DB."""
from base64 import b64decode
from hashlib import sha256
from io import BytesIO
import json
import subprocess
import urllib.error
import urllib.parse
import urllib.request
from uuid import uuid4
from xml.etree import ElementTree as ET
from zipfile import ZipFile

PNG = b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jf2sAAAAASUVORK5CYII=")


def verify_expenses(req, http, base, api, other_org, customer):
    def fresh():
        return str(uuid4())

    supplier, category, entry, attach = (fresh() for _ in range(4))
    expense = api + "/expenses"
    category_url = expense + "/categories/" + category
    entry_url = expense + "/" + entry
    file_url = entry_url + "/attachments/" + attach
    partner_body = {"name": "Smoke Supplier", "country": "SI", "kind": "SUPPLIER",
                    "paymentDays": 10, "discount": "0", "active": True}
    req(api + "/partners/" + supplier, 200, "PUT", partner_body, csrf=True)
    label = "Smoke supplies " + category[:8]
    req(category_url, 403, "PUT", {"version": 0, "name": label, "active": True})
    assert req(category_url, 200, "PUT", {"version": 0, "name": label, "active": True}, csrf=True)["version"] == 1
    req(expense + "/categories/" + fresh(), 409, "PUT",
        {"version": 0, "name": label.upper(), "active": True}, csrf=True)

    body = {"version": 0, "supplierId": supplier, "categoryId": category, "documentNumber": "SUP-011",
            "description": "Paper and supplies", "documentDate": "2026-01-03", "dueDate": "2026-01-06",
            "grossAmount": "19.57", "currency": "EUR", "note": "Internal record only"}
    req(entry_url, 403, "PUT", body)
    for invalid in [{"grossAmount": "19.571"}, {"grossAmount": "0"}, {"grossAmount": "1E+50"},
                    {"grossAmount": "1E+2147483647"}, {"supplierId": customer}, {"currency": "USD"},
                    {"categoryId": fresh()}, {"dueDate": "2026-01-02"}]:
        req(entry_url, 400, "PUT", {**body, **invalid}, csrf=True)
    saved = req(entry_url, 200, "PUT", body, csrf=True)
    assert saved["gross_amount"] == "19.57" and saved["supplier_name"] == "Smoke Supplier" and saved["attachments"] == []
    req(expense + "/" + fresh(), 409, "PUT", {**body, "documentNumber": "sup-011"}, csrf=True)
    req(entry_url, 409, "PUT", body, csrf=True)
    req(expense + "?page=-1", 400)
    assert entry in {e["id"] for e in req(expense + "?q=pApEr&year=2026&categoryId=" + category)}
    assert req(expense + "?q=Paper&year=2025&categoryId=" + category) == []
    assert req(expense + "?q=Paper&categoryId=" + fresh()) == []
    req(f"/api/v1/organizations/{other_org}/expenses/{entry}", 403)

    def workbook(path, expected_name):
        with http.open(base + path, timeout=10) as result:
            assert result.headers["Content-Disposition"] == f'attachment; filename="{expected_name}"'
            assert "no-store" in result.headers["Cache-Control"]
            assert result.headers["X-Content-Type-Options"] == "nosniff"
            assert result.headers.get_content_type() == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            with ZipFile(BytesIO(result.read())) as book:
                assert not any("external" in p or "vba" in p for p in book.namelist())
                return ET.fromstring(book.read("xl/worksheets/sheet1.xml"))

    ns = {"x": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
    def cell(sheet, ref):
        row = sheet.find(f".//x:c[@r='{ref}']", ns)
        if row is None:
            return None
        return row.get("t"), "".join(row.itertext())

    xlsx = expense + "/xlsx"
    req(f"/api/v1/organizations/{other_org}/expenses/xlsx", 403)
    req(xlsx + "?year=1899", 400)
    req(xlsx + "?locale=de", 400)
    try:
        urllib.request.urlopen(base + xlsx, timeout=10)
        raise AssertionError("Anonymous expense export unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    tests = xlsx + "?q=pApEr&year=2026&categoryId=" + category
    active_sheet = workbook(tests, "mybiz-expenses-active-2026-sl.xlsx")
    assert cell(active_sheet, "A1") == ("inlineStr", "Aktivni stroški")
    assert cell(active_sheet, "C4") == ("inlineStr", "Smoke Supplier")
    assert cell(active_sheet, "D4") == ("inlineStr", "SUP-011")
    assert cell(active_sheet, "G4") == ("n", "19.57")
    assert len(active_sheet.findall(".//x:row", ns)) == 4
    assert "Internal record only" not in "".join(active_sheet.itertext())
    assert len(workbook(tests + "&archived=true", "mybiz-expenses-archive-2026-sl.xlsx").findall(".//x:row", ns)) == 3

    bulk_supplier = fresh()
    req(api + "/partners/" + bulk_supplier, 200, "PUT", {**partner_body, "name": "Bulk export supplier"}, csrf=True)
    for idx in range(26):
        req(expense + "/" + fresh(), 200, "PUT", {**body, "supplierId": bulk_supplier, "documentNumber": f"=KEEP-{idx:03}",
            "description": 'Žaga & <deli> \n_x000A_', "documentDate": "2099-01-03", "dueDate": None,
            "grossAmount": "123456789012345.67" if idx == 25 else "0.01"}, csrf=True)
    filters = urllib.parse.urlencode({"q": "=KEEP-", "year": 2099, "categoryId": category})
    assert len(req(expense + "?" + filters)) == 25
    large_sheet = workbook(xlsx + "?" + filters + "&locale=en&page=1", "mybiz-expenses-active-2099-en.xlsx")
    assert len(large_sheet.findall(".//x:row", ns)) == 29
    assert large_sheet.find(".//x:f", ns) is None
    assert {cell(large_sheet, f"D{i}") for i in range(4,30)} == {("inlineStr", f"=KEEP-{i:03}") for i in range(26)}
    assert cell(large_sheet, "F4") == ("inlineStr", "Žaga & <deli> \n_x005F_x000A_")
    assert cell(large_sheet, "B4") is None
    assert ("inlineStr", "123456789012345.67") in {cell(large_sheet, f"G{i}") for i in range(4,30)}

    def upload(path, name, data, expected, with_csrf=True):
        headers = {"Content-Type": "application/octet-stream"}
        if with_csrf:
            token = req("/api/v1/auth/csrf")
            headers[token["headerName"]] = token["token"]
        target = path + "?name=" + urllib.parse.quote(name, safe="")
        request = urllib.request.Request(base + target, data, method="PUT", headers=headers)
        try:
            with http.open(request, timeout=15) as result:
                assert result.status == expected, (result.status, expected)
                return json.load(result)
        except urllib.error.HTTPError as error:
            assert error.code == expected, (error.code, expected, error.read()[:200])

    upload(file_url, "scan.png", PNG, 403, False)
    upload(file_url, "scan.png", b"unrecognized data", 415)
    # curl polls for an early 413 while uploading rather than treating a rejected body as a broken pipe.
    token = req("/api/v1/auth/csrf")
    cookie_request = urllib.request.Request(base + file_url)
    next(handler.cookiejar for handler in http.handlers if hasattr(handler,"cookiejar")).add_cookie_header(cookie_request)
    oversize = subprocess.run(["curl", "--max-time", "15", "--silent", "--show-error", "--output", "/dev/null",
        "--write-out", "%{http_code}", "--request", "PUT",
        "--header", "Content-Type: application/octet-stream", "--header", "Expect: 100-continue",
        "--header", token["headerName"] + ": " + token["token"],
        "--header", "Cookie: " + cookie_request.get_header("Cookie"), "--data-binary", "@-",
        base + file_url + "?name=too-big.png"], input=b"x" * (8*1024*1024+1), capture_output=True)
    assert oversize.stdout == b"413", (oversize.returncode, oversize.stdout, oversize.stderr)
    attachment = upload(file_url, "../scan with spaces.html", PNG, 200)
    assert attachment["file_name"] == "scan_with_spaces.png"
    assert attachment["sha256"] == sha256(PNG).hexdigest() and attachment["size"] == len(PNG)
    assert upload(file_url, "scan with spaces.html", PNG, 200) == attachment
    upload(file_url, "other name.png", PNG, 409)
    # This exercises the path-specific proxy upload limit above the Nginx 1 MiB default.
    larger = b"\xff\xd8\xff" + b"x" * (1024*1024)
    result = upload(entry_url + "/attachments/" + fresh(), "large.jpg", larger, 200)
    assert result["size"] == len(larger) and result["media_type"] == "image/jpeg"
    req(f"/api/v1/organizations/{other_org}/expenses/{entry}/attachments/{attach}", 403)
    req(expense + "/" + fresh() + "/attachments/" + attach, 404)
    try:
        urllib.request.urlopen(base + file_url, timeout=10)
        raise AssertionError("Anonymous attachment download unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    with http.open(base + file_url, timeout=10) as result:
        assert result.headers["Content-Disposition"] == 'attachment; filename="scan_with_spaces.png"'
        assert "no-store" in result.headers["Cache-Control"]
        assert result.headers["X-Content-Type-Options"] == "nosniff"
        assert result.read() == PNG
    for i in range(8):
        upload(entry_url + "/attachments/" + fresh(), f"scan-{i}.png", PNG, 200)
    upload(entry_url + "/attachments/" + fresh(), "eleventh.png", PNG, 409)
    assert len(req(entry_url)["attachments"]) == 10

    updated = req(category_url, 200, "PUT", {"version": 1, "name": label+" (renamed)", "active": False}, csrf=True)
    assert updated["version"] == 2 and not updated["active"]
    req(category_url, 409, "PUT", {"version": 1, "name": label, "active": True}, csrf=True)
    req(api + "/partners/" + supplier, 200, "PUT", {**partner_body, "name": "Renamed Supplier", "active": False}, csrf=True)
    req(expense + "/" + fresh(), 400, "PUT", {**body, "documentNumber": "SUP-022"}, csrf=True)
    saved = req(entry_url, 200, "PUT", {**body, "version": 1, "grossAmount": "20.1"}, csrf=True)
    assert saved["gross_amount"] == "20.10" and saved["supplier_name"] == "Smoke Supplier"
    assert saved["category_name"] == label+" (renamed)" and saved["version"] == 2
    req(entry_url + "/archive", 409, "PUT", {"version": 1}, csrf=True)
    archived = req(entry_url + "/archive", 200, "PUT", {"version": 2}, csrf=True)
    assert archived["archived"] and archived["version"] == 3
    assert req(entry_url + "/archive", 200, "PUT", {"version": 2}, csrf=True) == archived
    upload(entry_url + "/attachments/" + fresh(), "new.png", PNG, 409)
    req(entry_url, 409, "PUT", {**body, "version": 3}, csrf=True)
    assert req(expense + "?q=SUP-011") == []
    assert [row["id"] for row in req(expense + "?q=SUP-011&archived=true")] == [entry]
    archived_sheet = workbook(tests + "&archived=true&locale=en", "mybiz-expenses-archive-2026-en.xlsx")
    assert cell(archived_sheet, "A1") == ("inlineStr", "Archived expenses")
    assert cell(archived_sheet, "G4") == ("n", "20.10")
    assert len(workbook(tests, "mybiz-expenses-active-2026-sl.xlsx").findall(".//x:row", ns)) == 3
    with http.open(base + file_url, timeout=10) as result:
        assert result.read() == PNG
    # Active supplier for the independent Chromium workflow.
    req(api + "/partners/" + fresh(), 200, "PUT", {**partner_body, "name": "Browser Supplier"}, csrf=True)
    print("Expenses passed: exact EUR, versions, duplicates, scoped XLSX with all filtered rows, CSRF, bounded attachments and archive")
    return entry
