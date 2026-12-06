"""Authenticated local archive checks. Only synthetic files and records."""
import hashlib
import json
import subprocess
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

XML = b'\xef\xbb\xbf<?xml version="1.0" encoding="UTF-8"?><ExampleReceipt>Test only</ExampleReceipt>\n'
PDF = b'%PDF-1.7\nSynthetic archive content, not a legal document.\n'


def verify_tax_archive(req, http, base, api, other_org):
    root = api + "/tax/filing-archive/2025"
    absent = f"/api/v1/organizations/{other_org}/tax/filing-archive/2025"
    archive_id = str(uuid4())
    path = root + "/" + archive_id
    receipt = path + "/files/RECEIPT"
    document = path + "/files/RETURN_COPY"
    body = {"kind": "ORIGINAL", "edpReference": "edp-SAMPLE-13", "filedOn": "2025-03-07",
            "reviewRevision": 2, "note": "Synthetic archive record"}
    req(path, 403, "PUT", body)
    req(absent, 403)
    req(root + "?page=-1", 400)
    assert req(root)["rows"] == []

    for invalid in [{"edpReference": "missing prefix"}, {"filedOn": "2024-12-31"}, {"filedOn": "9999-12-30"},
                    {"reviewRevision": 800}, {"priorId": str(uuid4())}, {"note": "x"*401}]:
        req(path, 400, "PUT", {**body, **invalid}, csrf=True)

    def repeat(_):
        return req(path, 200, "PUT", body, csrf=True)

    with ThreadPoolExecutor(max_workers=4) as threads:
        results = list(threads.map(repeat, range(5)))
    saved = results[0]
    assert all(r == saved for r in results)
    assert saved["edp_reference"] == "EDP-SAMPLE-13" and saved["review_revision"] == 2 and saved["files"] == []
    req(path, 409, "PUT", {**body, "note": "Changed retry"}, csrf=True)
    req(root + "/" + str(uuid4()), 409, "PUT", {**body, "edpReference": "EDP-SAMPLE-13"}, csrf=True)
    assert [r["id"] for r in req(root + "?q=sample-13")["rows"]] == [archive_id]
    assert req(root + "?q=other")["rows"] == []
    req(absent + "/" + archive_id, 403)

    def upload(endpoint, name, data, expected, with_csrf=True):
        headers = {"Content-Type": "application/octet-stream"}
        if with_csrf:
            token = req("/api/v1/auth/csrf")
            headers[token["headerName"]] = token["token"]
        target = endpoint + "?name=" + urllib.parse.quote(name, safe="")
        request = urllib.request.Request(base + target, data, method="PUT", headers=headers)
        try:
            with http.open(request, timeout=15) as result:
                assert result.status == expected, (result.status, expected)
                return json.load(result)
        except urllib.error.HTTPError as error:
            assert error.code == expected, (error.code, expected, error.read()[:200])

    upload(receipt, "signed.xml", XML, 403, False)
    upload(absent + "/" + archive_id + "/files/RECEIPT", "signed.xml", XML, 403)
    upload(receipt, "signed.pdf", PDF, 415)
    upload(receipt, "signed.xml", b"unrecognized data", 415)
    upload(document, "signed.html", XML, 415)

    token = req("/api/v1/auth/csrf")
    cookie_request = urllib.request.Request(base + receipt)
    next(handler.cookiejar for handler in http.handlers if hasattr(handler,"cookiejar")).add_cookie_header(cookie_request)
    oversize = subprocess.run(["curl", "--max-time", "15", "--silent", "--show-error", "--output", "/dev/null",
        "--write-out", "%{http_code}", "--request", "PUT",
        "--header", "Content-Type: application/octet-stream", "--header", "Expect: 100-continue",
        "--header", token["headerName"] + ": " + token["token"],
        "--header", "Cookie: " + cookie_request.get_header("Cookie"), "--data-binary", "@-",
        base + receipt + "?name=too-big.xml"], input=b"x" * (8*1024*1024+1), capture_output=True)
    assert oversize.stdout == b"413", (oversize.returncode, oversize.stdout, oversize.stderr)

    with_xml = upload(receipt, "../sample signed.xml", XML, 200)
    meta = with_xml["files"][0]
    assert meta == {"slot":"RECEIPT", "file_name":"sample_signed.xml", "format":"XML",
                    "sha256":hashlib.sha256(XML).hexdigest(), "size":len(XML)}
    assert upload(receipt, "sample signed.xml", XML, 200) == with_xml
    upload(receipt, "sample signed.xml", XML+b" ", 409)
    large = PDF + b"x" * (1024*1024)
    uploaded = upload(document, "filed.pdf", large, 200)
    assert len(uploaded["files"]) == 2
    assert next(f for f in uploaded["files"] if f["slot"] == "RETURN_COPY")["size"] == len(large)
    def check_attachment(endpoint, data, name):
        with http.open(base + endpoint, timeout=10) as result:
            assert result.headers.get_content_type() == "application/octet-stream"
            assert result.headers["Content-Disposition"] == f'attachment; filename="{name}"'
            assert result.headers["X-Content-Type-Options"] == "nosniff"
            assert "sandbox; default-src 'none'" in result.headers.get_all("Content-Security-Policy", [])
            assert "no-store" in result.headers["Cache-Control"]
            assert int(result.headers["Content-Length"]) == len(data)
            assert result.read() == data

    check_attachment(receipt, XML, "sample_signed.xml")
    check_attachment(document, large, "filed.pdf")
    req(absent + "/" + archive_id + "/files/RECEIPT", 403)
    req(api + "/tax/filing-archive/2024/" + archive_id + "/files/RECEIPT", 404)
    try:
        urllib.request.urlopen(base + receipt, timeout=10)
        raise AssertionError("Anonymous receipt download unexpectedly succeeded")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code

    correction = {**body, "kind": "CORRECTION", "edpReference": "EDP-SAMPLE-14", "priorId": archive_id,
                  "filedOn": "2025-03-08"}
    repair = root + "/" + str(uuid4())
    req(repair, 400, "PUT", {**correction, "filedOn": "2025-03-06"}, csrf=True)
    req(repair, 400, "PUT", {**correction, "priorId": str(uuid4())}, csrf=True)
    assert req(repair, 200, "PUT", correction, csrf=True)["prior_reference"] == "EDP-SAMPLE-13"

    # A saved original is opaque: XML BOM, byte order, non-ASCII text and
    # CRLF must survive both upload and download without transcoding.
    receipt_text = '<?xml version="1.0" encoding="UTF-16"?>\r\n<Receipt>Številka – 1</Receipt>\r\n'
    for suffix, codec, bom in [("LE", "utf-16-le", b"\xff\xfe"), ("BE", "utf-16-be", b"\xfe\xff")]:
        local = root + "/" + str(uuid4())
        slot = local + "/files/RECEIPT"
        name = f"receipt_{suffix.lower()}.xml"
        data = bom + receipt_text.encode(codec)
        req(local, 200, "PUT", {**body, "edpReference": f"EDP-UTF16-{suffix}"}, csrf=True)
        upload(slot, name, data[2:], 415)  # Without a BOM there is no UTF-16 format hint.
        expected = {"slot":"RECEIPT", "file_name":name, "format":"XML",
                    "sha256":hashlib.sha256(data).hexdigest(), "size":len(data)}
        saved_encoding = upload(slot, name, data, 200)
        assert saved_encoding["files"] == [expected]
        assert upload(slot, name, data, 200) == saved_encoding
        upload(slot, name, data + "\r\n".encode(codec), 409)
        check_attachment(slot, data, name)
    req(path + "/invalidate", 400, "PUT", {"reason": ""}, csrf=True)
    invalid = req(path + "/invalidate", 200, "PUT", {"reason": "Synthetic invalid entry"}, csrf=True)
    assert invalid["invalid_reason"] == "Synthetic invalid entry" and len(invalid["files"]) == 2
    assert invalid == req(path + "/invalidate", 200, "PUT", {"reason": "Synthetic invalid entry"}, csrf=True)
    req(path + "/invalidate", 409, "PUT", {"reason": "Changed retry"}, csrf=True)
    empty = root + "/" + str(uuid4())
    req(empty, 200, "PUT", {**body, "edpReference": "EDP-EMPTY-15"}, csrf=True)
    req(empty + "/invalidate", 200, "PUT", {"reason": "Empty archive record"}, csrf=True)
    upload(empty + "/files/RECEIPT", "scan.xml", XML, 409)
    with http.open(base + receipt, timeout=10) as result:
        assert result.read() == XML
    req(root + "/" + str(uuid4()), 400, "PUT",
        {**correction, "edpReference": "EDP-SAMPLE-16"}, csrf=True)
    assert req(root + "/" + str(uuid4()), 200, "PUT", body, csrf=True)["invalid_reason"] is None
    assert req(api + "/tax/filing-archive/2024")["rows"] == []
    print("Tax archive passed: local and correction references, review linkage, exact UTF-8/UTF-16 bytes and checksums, guarded uploads/downloads, and immutable invalidation")
