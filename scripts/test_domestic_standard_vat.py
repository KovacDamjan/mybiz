"""Authenticated, disposable full-rate VAT review test with a synthetic FURS directory."""
from datetime import datetime, timedelta
from pathlib import Path
import os
import shutil
import subprocess
from uuid import uuid4
from zoneinfo import ZoneInfo


def verify_domestic_vat(req, api):
    vat_path = api + "/invoice-settings/vat-status"
    previous = req(vat_path)
    original_issuer = req(api)
    if previous["status"] == "OTHER" and previous.get("fursStatus"):
        raise AssertionError("This scenario requires a disposable, unregistered or exempt issuer fixture")

    def index(status):
        data = f"12345678\t87654321\tSynthetic VAT issuer\tTest street 1\t1000\tLjubljana\t{status}\n"
        fixture = os.environ.get("VAT_SYNTHETIC_INDEX")
        if fixture:
            Path(fixture).write_text(data, encoding="utf-8")
        else:
            subprocess.run(
                ["docker", "compose", "exec", "-T", "backend", "sh", "-ec",
                 "cat > /app/partner-directory/index.tsv"], input=data.encode(), check=True,
            )

    today = datetime.now(ZoneInfo("Europe/Ljubljana")).date()
    yesterday = today - timedelta(days=1)
    buyer = str(uuid4())
    req(api + "/partners/" + buyer, 200, "PUT", {
        "name":"Synthetic VAT client", "kind":"CUSTOMER", "active":True, "country":"SI",
        "address":"Test street 2", "postalCode":"1000", "city":"Ljubljana",
        "paymentDays":10, "discount":"0",
    }, csrf=True)
    req(api, 200, "PUT", {
        "legalName":"Synthetic VAT issuer", "address":"Test street 1", "postalCode":"1000",
        "city":"Ljubljana", "taxNumber":"12345678", "iban":"SI56191000000123438",
    }, csrf=True)
    req(vat_path, 200, "PUT", {"expectedRevision":previous["revision"],"status":"UNCONFIRMED"}, csrf=True)
    index("LIMITED")
    checked = req(vat_path + "/from-directory", 200, "POST", csrf=True)
    assert checked["profile"]["fursStatus"] == "LIMITED"

    path = api + "/invoice-drafts/" + str(uuid4())
    args = {
        "version":0, "partnerId":buyer, "invoiceDate":today.isoformat(),
        "dueDate":(today+timedelta(days=10)).isoformat(), "serviceDate":today.isoformat(),
        "serviceStartDate":yesterday.isoformat(), "notes":"Synthetic taxable IT service",
        "documentDiscount":"0", "domesticStandardVat":True,
        "lines":[{"description":"Software support","unit":"h","quantity":"1","price":"100","discount":"0"}],
    }
    try:
        assert req(path, 200, "PUT", args, csrf=True)["domestic_standard_vat"] is True
        assert req(path)["domestic_standard_vat"] is True
        req(path + "/official-preview?version=1", 409)
        assert "VAT_STATUS_STANDARD_EVIDENCE" in req(path + "/issue-readiness")["activationBlocks"]
        index("IDENTIFIED")
        reg = req(vat_path + "/from-directory", 200, "POST", csrf=True)
        assert reg["profile"]["status"] == "OTHER" and reg["profile"]["fursStatus"] == "IDENTIFIED"
        preview = req(path + "/official-preview?version=1")
        assert preview["netTotal"] == "100.00" and preview["vatAmount"] == "22.00" and preview["total"] == "122.00", preview
        assert preview["vatRate"] == "22" and preview["sellerVatNumber"] == "SI12345678"
        assert preview["serviceStartDate"] == yesterday.isoformat() and not req(path)["test_issuance"]
        readiness = req(path + "/issue-readiness")
        assert readiness["dataComplete"] and readiness["liveIssuanceEnabled"] and not readiness["activationBlocks"]
        pre = req(path + "/draft-pdf?version=1&locale=en")
        assert not req(path)["test_issuance"]  # PDF view does not lock or number.
        send = {"version":1,"reviewFingerprint":preview["reviewFingerprint"],"acknowledged":True}
        index("NOT_LISTED")
        req(path + "/issue-reviewed", 409, "POST", send, csrf=True)
        index("IDENTIFIED")
        issued = req(path + "/issue-reviewed", 200, "POST", send, csrf=True)
        assert issued["test_number"].startswith("TEST-")
        assert req(path + "/issue-reviewed", 200, "POST", send, csrf=True) == issued
        snapshot = req(path + "/test-issuance")
        assert snapshot["vatAmount"] == "22.00" and snapshot["total"] == "122.00"
        assert snapshot["serviceStartDate"] == yesterday.isoformat()
        assert req(vat_path)["fursStatus"] == "IDENTIFIED"
        numbered = req(path + "/test-issuance/pdf?locale=en")
        if shutil.which("pdftotext"):
            for blob in (pre, numbered):
                txt = subprocess.check_output(["pdftotext","-","-"],input=blob).decode()
                assert all(x in txt for x in ("Taxable amount", "VAT 22 %", "100.00", "22.00", "122.00")), txt
                assert "Article 94" not in txt
        assert not req(path).get("official_issued")
        print("Domestic VAT review verified: synthetic FURS and stale-status rejection, frozen test PDF and date range, no official issuance")
    finally:
        current = req(vat_path)
        restore = {"expectedRevision":current["revision"],"status":previous["status"]}
        if previous["status"] == "SI_SMALL_BUSINESS_EXEMPT":
            restore.update(validFrom=previous["validFrom"],validThrough=previous["validThrough"],attested=True)
        req(api, 200, "PUT", {
            "legalName":original_issuer["legal_name"], "address":original_issuer["address"],
            "postalCode":original_issuer["postal_code"], "city":original_issuer["city"],
            "taxNumber":original_issuer["tax_number"], "registrationNumber":original_issuer["registration_number"],
            "iban":original_issuer["iban"],
        }, csrf=True)
        req(vat_path, 200, "PUT", restore, csrf=True)
        fixture = os.environ.get("VAT_SYNTHETIC_INDEX")
        if fixture:
            Path(fixture).unlink(missing_ok=True)
        else:
            subprocess.run(["docker","compose","exec","-T","backend","rm","-f","/app/partner-directory/index.tsv"], check=True)
