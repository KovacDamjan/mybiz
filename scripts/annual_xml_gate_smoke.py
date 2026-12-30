"""Disposable API smoke: no XML attachment, network submission or real data."""
import json
import urllib.error
import urllib.request
from uuid import uuid4


def verify_annual_xml_gate(req, http, base, api):
    root = api + "/tax/annual-review"
    readiness = req(root + "/2026/ddd-xml/readiness")
    revision = readiness["revision"]
    assert readiness["year"] == 2026 and readiness["downloadAvailable"] is False, readiness
    assert {"BUSINESS_VALIDATION_REQUIRED", "EDAVKI_TEST_IMPORT_REQUIRED"} <= set(readiness["blockers"])
    stale = req(root + f"/2026/ddd-xml/readiness?revision={revision+1}")
    assert stale["revision"] == revision and "REVISION_CHANGED" in stale["blockers"]
    req(root + "/2026/ddd-xml/readiness?revision=0", 400)
    provisional = req(root + "/2027/ddd-xml/readiness")
    assert provisional["downloadAvailable"] is False and "SCHEMA_NOT_VERIFIED" in provisional["blockers"]
    other = f"/api/v1/organizations/{uuid4()}/tax/annual-review/2026/ddd-xml"
    req(other + "/readiness", 403)
    req(other + "?revision=1", 403)
    req(other + "/preview?revision=1", 403)
    req(root + "/2026/ddd-xml/preview?revision=0", 400)
    req(root + "/2026/ddd-xml/preview?revision="+str(revision+1), 409)
    for year, requested in ((2026,max(1,revision)),(2027,1)):
        try:
            http.open(base + root + f"/{year}/ddd-xml?revision={requested}", timeout=10)
        except urllib.error.HTTPError as error:
            assert error.code == 409, error.code
            assert not error.headers.get("Content-Disposition") and not error.headers.get("Location")
            assert error.headers.get_content_type() == "application/json"
            assert "no-store" in error.headers["Cache-Control"]
            blocked = json.load(error)
            assert blocked["downloadAvailable"] is False and blocked["year"] == year
        else:
            raise AssertionError("Unverified DDD download must fail closed")
    try:
        urllib.request.urlopen(base+root+"/2026/ddd-xml/readiness", timeout=10)
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code
    else:
        raise AssertionError("Anonymous DDD readiness was allowed")
    print("DDD XML API: owner-only, latest revision, 2027 schema gate, and no XML while official acceptance is missing.")
