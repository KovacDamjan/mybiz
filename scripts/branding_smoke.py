"""Synthetic logo fixtures and authenticated PDF branding regression checks."""
import hashlib
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import urllib.error
import urllib.request
import uuid
import zlib


def png(color=(23, 106, 72), width=48, height=16, alpha=255, marker=True):
    def chunk(name, data):
        return struct.pack(">I", len(data)) + name + data + struct.pack(">I", zlib.crc32(name + data))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + (chunk(b"tEXt", b"Comment\0Synthetic private metadata") if marker else b"")
            + chunk(b"IDAT", zlib.compress((b"\0" + bytes((*color, alpha)) * width) * height))
            + chunk(b"IEND", b""))


def put_logo(req, http, base, url, payload, status=204, mime="image/png", csrf=True):
    headers = {"Content-Type": mime}
    if csrf:
        token = req("/api/v1/auth/csrf")
        headers[token["headerName"]] = token["token"]
    request = urllib.request.Request(base + url, payload, headers, method="PUT")
    try:
        with http.open(request, timeout=10) as response:
            actual = response.status
    except urllib.error.HTTPError as error:
        actual = error.code
    assert actual == status, (actual, status)


def verify_branding(req, http, base, api, other_org, quote, draft, with_test):
    endpoint = api + "/document-logo"
    other = f"/api/v1/organizations/{other_org}/document-logo"
    req(endpoint, 404)
    req(other, 403)
    anonymous = urllib.request.Request(base + endpoint)
    try:
        urllib.request.urlopen(anonymous, timeout=10)
        raise AssertionError("Anonymous logo read was allowed")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    green, blue = (23, 106, 72), (19, 62, 187)
    source = png(green)
    put_logo(req, http, base, endpoint, source, 403, csrf=False)
    put_logo(req, http, base, other, source, 403)
    put_logo(req, http, base, endpoint, b"<svg/>", 415, mime="image/svg+xml")
    put_logo(req, http, base, endpoint, b"<svg/>", 400)
    put_logo(req, http, base, endpoint, source[:-16], 400)
    put_logo(req, http, base, endpoint, png(width=1025), 400)
    put_logo(req, http, base, endpoint, bytes(1024*1024+1), 413)
    req(endpoint, 404)

    def save_quote():
        url = api + "/quotes/" + str(uuid.uuid4())
        assert req(url, 200, "PUT", quote, csrf=True)["version"] == 1
        return lambda locale: req(url + "/pdf?version=1&locale=" + locale)

    def check_pdf(pdf, color=None):
        assert (b"/Subtype /Image" in pdf) == (color is not None)
        if color and shutil.which("pdfimages"):
            with tempfile.TemporaryDirectory() as work:
                prefix = Path(work) / "image"
                subprocess.run(["pdfimages", "-", str(prefix)], input=pdf, check=True, capture_output=True)
                payload = Path(str(prefix) + "-000.ppm").read_bytes()
                assert payload.endswith(bytes(color)), payload[-12:]
        if color and os.environ.get("MYBIZ_BRANDING_VISUAL_DIR"):
            Path(os.environ["MYBIZ_BRANDING_VISUAL_DIR"], f"branding-{color[2]}.pdf").write_bytes(pdf)

    old_quote = save_quote()
    check_pdf(old_quote("sl"))
    put_logo(req, http, base, endpoint, source)
    with http.open(base + endpoint, timeout=10) as response:
        assert response.headers.get_content_type() == "image/png"
        assert response.headers["X-Content-Type-Options"] == "nosniff"
        assert "no-store" in response.headers["Cache-Control"]
        normalized = response.read()
        assert normalized.startswith(b"\x89PNG") and b"Synthetic private metadata" not in normalized

    saved_quote = save_quote()
    check_pdf(saved_quote("sl"), green)
    check_pdf(old_quote("en"))

    if with_test:
        path = api + "/invoice-drafts/" + str(uuid.uuid4())
        assert req(path, 200, "PUT", draft, csrf=True)["version"] == 1
        req(path + "/issue-test", 200, "POST", {"version":1}, csrf=True)
        snapshot = req(path + "/test-issuance")
        assert snapshot["logoDigest"] == hashlib.sha256(normalized).hexdigest() and "logoPng" not in snapshot
        check_pdf(req(path + "/test-issuance/pdf?locale=sl"), green)

    put_logo(req, http, base, endpoint, png(blue, alpha=180))
    blue_quote = save_quote()
    check_pdf(blue_quote("en"), blue)
    check_pdf(saved_quote("en"), green)
    req(other, 403, "DELETE", csrf=True)
    req(endpoint, 403, "DELETE")
    req(endpoint, 204, "DELETE", csrf=True)
    req(endpoint, 404)
    check_pdf(save_quote()("sl"))
    check_pdf(blue_quote("sl"), blue)
    check_pdf(saved_quote("sl"), green)
    if with_test:
        assert req(path + "/test-issuance") == snapshot
        check_pdf(req(path + "/test-issuance/pdf?locale=en"), green)
    print("Document branding passed: secure upload, metadata removal, frozen quote and invoice PDFs, logo replacement and removal")
