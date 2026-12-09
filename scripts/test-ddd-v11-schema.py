#!/usr/bin/env python3
"""Offline structural probe for the pinned official DDD v11 XSD. No exporter."""

import argparse
import json
from decimal import Decimal
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.request import ProxyHandler, build_opener
from unittest import TestCase

from lxml import etree as xml


FILES = {
    "DDD_DDD_11.xsd": (340980, "12537c2680c7c3d8232fd07be01ffb91eeeb6331a31d29d6b2b9b93556718458"),
    "EDP-Common-1.xsd": (21718, "51134b944aefb468e697c3ce61f3fa10bdf6ba4adc64bd9c29cb0fdf457f4ffd"),
}
ROOT, COMMON = FILES
LOCAL_BASE = "https://mybiz-schema.invalid/"
F = "http://edavki.durs.si/Documents/Schemas/" + ROOT
EDP = "http://edavki.durs.si/Documents/Schemas/" + COMMON
XSI = "http://www.w3.org/2001/XMLSchema-instance"
XS = "http://www.w3.org/2001/XMLSchema"


class PinnedDependency(xml.Resolver):
    def __init__(self, dependency):
        self.dependency = dependency

    def resolve(self, url, public_id, context):
        if url != LOCAL_BASE + COMMON or public_id is not None:
            raise OSError("Unpinned XSD dependency")
        return self.resolve_string(self.dependency, context, base_url=url)


def parser():
    return xml.XMLParser(resolve_entities=False, load_dtd=False, no_network=True,
                         recover=False, huge_tree=False)


def parse_without_doctype(payload, p, url=None):
    doc = xml.fromstring(payload, parser=p, base_url=url)
    if doc.getroottree().docinfo.doctype:
        raise ValueError("DOCTYPE is not permitted")
    return doc


def read_pin(path, name):
    size, digest = FILES[name]
    with (path / name).open("rb") as f:
        data = f.read(size + 1)
    if len(data) != size or sha256(data).hexdigest() != digest:
        raise ValueError(f"{name}: unreviewed bytes; check the official registry")
    return data


def schema_from_cache(path):
    entry = read_pin(path, ROOT)
    dependency = read_pin(path, COMMON)
    common = parse_without_doctype(dependency, parser(), LOCAL_BASE + COMMON)
    if common.findall(f"{{{XS}}}import") or common.findall(f"{{{XS}}}include"):
        raise ValueError("Unexpected common schema dependency")
    p = parser()
    p.resolvers.add(PinnedDependency(dependency))
    return xml.XMLSchema(parse_without_doctype(entry, p, LOCAL_BASE + ROOT))


def child(parent, name, value=None, ns=F, nil=False):
    e = xml.SubElement(parent, f"{{{ns}}}{name}")
    e.text = value
    if nil:
        e.set(f"{{{XSI}}}nil", "true")
    return e


# Ordered representative Part VI fields. Required-but-unpopulated elements
# use xsi:nil only to exercise the wire shape, not to assert portal rules.
PART_VI = (
    "E10 E20 E30 E40 E50 E60 E70 E75 E80 E83 E90 E100 E110 E115 E125 E127 "
    "E128 E130 E140 E150 E430 E500 E510 E520 E530 E560 E570 E580 E583 E590 "
    "E600 E610 E626 E630 E640 E650 E763 E765 E767 E770 E780 E790 E800 E810 "
    "E820 E830 E840 E850 E860 E870 E880 E890"
).split()


def fixture(with_annex=True, *, short_period=False):
    if with_annex and short_period:
        raise ValueError("The shortened-period probe has no Annex 16")
    env = xml.Element(f"{{{F}}}Envelope", nsmap={None: F, "edp": EDP, "xsi": XSI})
    header = child(env, "Header", ns=EDP)
    subject = child(header, "taxpayer", ns=EDP)
    # No taxpayer identification number, signature, or real identity.
    child(subject, "name", "MYBIZ SYNTHETIC SCHEMA PROBE - DO NOT FILE", ns=EDP)
    child(env, "Signatures", ns=EDP)
    body = child(env, "body")
    child(body, "bodyContent", ns=EDP)
    doc = child(body, "DDD_DDD")
    child(doc, "PeriodStart", "2026-02-01T00:00:00" if short_period else "2026-01-01T00:00:00")
    child(doc, "PeriodEnd", "2026-12-31T00:00:00")
    child(doc, "VrstaOdhodkov", "Normirani")
    ext = child(doc, "TaxSubjectExt")
    child(ext, "NosilecKmtDej", "false")
    child(ext, "Resident", "true")
    child(doc, "AccountingType", "Records")
    child(doc, "SocialSecurityType1", "false")
    child(doc, "SocialSecurityType1Amount", nil=True)
    child(doc, "SocialSecurityType2", "true")
    child(doc, "SocialSecurityType3", "false")
    child(doc, "SocialSecurityType3Amount", nil=True)
    for name in ("SocialSecurityType4", "BenefitType1", "BenefitType2", "BenefitType4", "BenefitType3"):
        child(doc, name, "false")
    status = child(doc, "AssessmentOfTaxStatus")
    child(status, "IsAssessmentOfTaxRegular", "true")
    for name in ("IsRegularTermination", "IsExtraordinaryTermination", "IsStatusChange",
                 "IsCompanyTransfer", "IsDebtEnforcement", "IsAfterTermination"):
        child(status, name, "false")
    child(doc, "NormRate", nil=True)
    change = child(doc, "MannerChange")
    for name in ("IsNormNextYear", "IsNotNormNextYear", "IsPavsalKD"):
        child(change, name, "false")
    for name in ("EnclosedAttAjpes", "StatementSendToAjpes", "EnclosedAtt01d"):
        child(doc, name, "false")
    child(doc, "EnclosedAtt01n", "true")
    part = child(doc, "Att01n")
    # Fixed independent arithmetic for an intentionally fictitious 35,000 EUR
    # accounting revenue and 900 EUR assessed advances. No statutory rounding.
    amounts = {"E10": "35000.00", "E30": "0.00", "E90": "0.00", "E130": "35000.00",
               "E500": "17000.00", "E510": "18000.00", "E630": "18000.00",
               "E763": "18000.00", "E780": "3600.00", "E810": "3600.00",
               "E830": "900.00", "E840": "2700.00"}
    for e in PART_VI:
        child(part, e, amounts.get(e), nil=e not in amounts)
    for suffix in "03 04 05 06 07a 08a 08a1 08b 09 10 11 12 13 13a 14a 14b 15".split():
        child(doc, "EnclosedAtt" + suffix, "false")
    child(doc, "EnclosedAtt16", "true" if with_annex else "false")
    if with_annex:
        annex = child(doc, "Att16")
        table = child(annex, "Table")
        row = child(table, "RowData")
        child(row, "RelatedPersonName", "MYBIZ FICTIONAL COUNTERPARTY")
        child(row, "TaxNo", "00000000")
        child(row, "RelationType", "B")
        child(row, "E10", "100.25")
        child(annex, "E10RelationTypeASum", "0.00")
        child(annex, "E10RelationTypeBSum", "100.25")
        child(annex, "E10RelationTypeCSum", "0.00")
        child(annex, "E10Sum", "100.25")
    for suffix in ("ZSRR1", "ZSRR2", "ZDavP4"):
        child(doc, "EnclosedAtt" + suffix, "false")
    child(doc, "ProgramSignature", "SYNTHETIC - DO NOT FILE")
    return env


def at(doc, path):
    return doc.find(path, namespaces={"d": F})


def verify_probe_envelope(doc, with_annex=False, *, short_period=False):
    """Match the whole fixed synthetic envelope apart from checked payloads."""
    expected = fixture(with_annex, short_period=short_period)
    editable = {f"{{{F}}}Att01n"}
    if with_annex:
        editable.add(f"{{{F}}}Att16")

    def scaffold(root):
        form = at(root, "d:body/d:DDD_DDD")

        def shape(node):
            children = tuple(shape(item) for item in node
                             if node is not form or item.tag not in editable)
            return node.tag, dict(node.attrib), node.text, node.tail, children

        return shape(root)

    if scaffold(doc) != scaffold(expected):
        raise ValueError("The fixed synthetic envelope or assessment profile changed")


def verify_part_vi(doc, expected):
    part = at(doc, "d:body/d:DDD_DDD/d:Att01n")
    if part is None or list(part.attrib) or [item.tag for item in part] != [f"{{{F}}}{code}" for code in PART_VI]:
        raise ValueError("Part VI field structure differs from the frozen source")
    for code, item in zip(PART_VI, part):
        attributes = {} if code in expected else {f"{{{XSI}}}nil": "true"}
        if dict(item.attrib) != attributes or item.text != expected.get(code) or len(item):
            raise ValueError(f"{code}: Part VI differs from the frozen source or invents a value")


# This exact fixture is generated from a rollback-only database test, not a
# real ledger. Reject arbitrary input, unknown fields or noncanonical cents.
CAPTURE_FIELDS = {"E10": "14400.01", "E30": "0.30", "E90": "0.30", "E830": "0.00"}
CALCULATED_FIELDS = {
    "E10": "14400.00", "E30": "0.00", "E90": "0.00", "E130": "14400.00",
    "E500": "10760.00", "E510": "3640.00", "E630": "3640.00", "E763": "3640.00",
    "E780": "728.00", "E830": "500.00",
}



def exact_fixture_json(raw):
    if len(raw) > 1024:
        raise ValueError("Unexpected capture size")

    def unique_members(entries):
        result = dict(entries)
        if len(result) != len(entries):
            raise ValueError("Duplicate fixture member")
        return result

    return json.loads(raw, object_pairs_hook=unique_members)


def capture_doc(raw, calculated=False, *, short_period=False):
    if calculated and short_period:
        raise ValueError("Do not apply full-year calculations to a shortened-period probe")
    data = exact_fixture_json(raw)
    label, revision, amounts = (
        ("MYBIZ_DDD_FICTIONAL_CALCULATION_2026", 4, CALCULATED_FIELDS) if calculated
        else ("MYBIZ_DDD_FICTIONAL_REVIEW_2026", 2, CAPTURE_FIELDS)
    )
    fields = {"fixture", "revision", "amounts"} | ({"annex16"} if calculated else set())
    if type(data) is not dict or set(data) != fields \
            or (calculated and data["annex16"] != "NONE") \
            or data["fixture"] != label \
            or type(data["revision"]) is not int or data["revision"] != revision \
            or data["amounts"] != amounts:
        raise ValueError("Only the expected rollback fixture is supported")

    doc = fixture(False, short_period=short_period)
    part = at(doc, "d:body/d:DDD_DDD/d:Att01n")
    for e in part:
        field = xml.QName(e).localname
        if field in data["amounts"]:
            e.attrib.pop(f"{{{XSI}}}nil", None)
            e.text = data["amounts"][field]
        else:
            e.set(f"{{{XSI}}}nil", "true")
            e.text = None
    return doc


def verify_capture_document(schema, doc, expected, *, short_period=False):
    schema.assertValid(doc)
    verify_probe_envelope(doc, short_period=short_period)
    verify_part_vi(doc, expected)


def check_capture(schema, raw, calculated=False):
    doc = parse_without_doctype(xml.tostring(capture_doc(raw, calculated), encoding="UTF-8"), parser())
    expected = CALCULATED_FIELDS if calculated else CAPTURE_FIELDS
    verify_capture_document(schema, doc, expected)
    return expected



ANNEX_ROWS = [
    dict(name="MYBIZ FICTIONAL ČEBELA", taxNo="10000001", kind="A", amount="0.10"),
    dict(name="MYBIZ FICTIONAL ŽOLNA", taxNo="10000002", kind="B", amount="0.20"),
    dict(name="MYBIZ FICTIONAL ŠKRJANEC", taxNo="10000004", kind="C", amount="100.01"),
]
ANNEX_TOTAL_CODES = {"A": "E10RelationTypeASum", "B": "E10RelationTypeBSum",
                     "C": "E10RelationTypeCSum", "all": "E10Sum"}


def annex_totals(rows):
    amounts = {kind: sum((Decimal(row["amount"]) for row in rows if row["kind"] == kind), Decimal("0.00"))
               for kind in "ABC"}
    return {f: format(n, ".2f") for f, n in {**amounts, "all": sum(amounts.values())}.items()}


def build_annex_capture(raw, calculated_raw):
    data = exact_fixture_json(raw)
    if type(data) is not dict or set(data) != {"fixture", "revision", "rows", "totals"} \
            or data["fixture"] != "MYBIZ_DDD_FICTIONAL_ANNEX16_2026" \
            or type(data["revision"]) is not int or data["revision"] != 5 \
            or data["rows"] != ANNEX_ROWS or data["totals"] != annex_totals(ANNEX_ROWS):
        raise ValueError("Only the expected fictional Annex 16 rows and totals are supported")
    doc = capture_doc(calculated_raw, calculated=True)
    flag = at(doc, "d:body/d:DDD_DDD/d:EnclosedAtt16")
    flag.text = "true"
    annex = xml.Element(f"{{{F}}}Att16")
    flag.addnext(annex)
    table = child(annex, "Table")
    for item in data["rows"]:
        row = child(table, "RowData")
        for code, key in (("RelatedPersonName", "name"), ("TaxNo", "taxNo"), ("RelationType", "kind"), ("E10", "amount")):
            child(row, code, item[key])
    for kind, code in ANNEX_TOTAL_CODES.items():
        child(annex, code, data["totals"][kind])
    return doc


def verify_annex_document(schema, doc):
    schema.assertValid(doc)
    verify_probe_envelope(doc, with_annex=True)
    verify_part_vi(doc, CALCULATED_FIELDS)
    annex = at(doc, "d:body/d:DDD_DDD/d:Att16")
    if annex is None or at(doc, "d:body/d:DDD_DDD/d:EnclosedAtt16").text != "true":
        raise ValueError("Annex 16 and its inclusion flag disagree")
    rows = [dict(name=at(row,"d:RelatedPersonName").text, taxNo=at(row,"d:TaxNo").text,
                 kind=at(row,"d:RelationType").text, amount=at(row,"d:E10").text)
            for row in at(annex,"d:Table")]
    actual_totals = {kind: at(annex,"d:" + code).text for kind,code in ANNEX_TOTAL_CODES.items()}
    if rows != ANNEX_ROWS or actual_totals != annex_totals(rows):
        raise ValueError("Restated Annex 16 rows or totals differ")


def substitute_fragment(doc, name, payload):
    if not payload.startswith(("<" + name + " ").encode("ascii")) or len(payload) > 4096:
        raise ValueError(f"Unexpected Java {name} fragment")
    fragment = parse_without_doctype(payload, parser())
    original = at(doc, "d:body/d:DDD_DDD/d:" + name)
    canonical = lambda node: xml.tostring(node, method="c14n", exclusive=True, with_comments=True)
    if original is None or canonical(fragment) != canonical(original):
        raise ValueError(f"Java {name} serialization differs from independently restated synthetic values")
    original.getparent().replace(original, fragment)


def rehearse_local_download(schema, calculated_raw, annex_raw=None, annex_fragment=None, part_vi_fragment=None):
    """Round-trip the exact synthetic file bytes, never writing a release artifact."""
    doc = capture_doc(calculated_raw, calculated=True) if annex_raw is None else build_annex_capture(annex_raw, calculated_raw)
    if annex_fragment is not None:
        substitute_fragment(doc, "Att16", annex_fragment)
    if part_vi_fragment is not None:
        substitute_fragment(doc, "Att01n", part_vi_fragment)

    def verify(candidate):
        if annex_raw is None:
            verify_capture_document(schema, candidate, CALCULATED_FIELDS)
        else:
            verify_annex_document(schema, candidate)

    return round_trip(doc, verify, "MYBIZ-SYNTHETIC-DO-NOT-FILE-DDD-DDD-2026.xml")


def round_trip(doc, verify, filename):
    verify(doc)
    payload = xml.tostring(doc, encoding="UTF-8", xml_declaration=True)
    if not payload.startswith(b"<?xml ") or payload.startswith(b"\xef\xbb\xbf"):
        raise ValueError("The synthetic file must be UTF-8 XML without leading bytes")
    headers = {
        "Content-Type": "application/xml; charset=UTF-8",
        "Content-Disposition": f'attachment; filename="{filename}"',
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff",
        "Content-Length": str(len(payload)),
    }

    class OfflineDownload(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != "/sample":
                self.send_error(404)
                return
            self.send_response(200)
            for name, value in headers.items():
                self.send_header(name, value)
            self.end_headers()
            self.wfile.write(payload)

        def log_message(self, *_):
            pass

    # Loopback only, with a fixed synthetic response and no input or upload.
    # Bypass any configured proxies so the file never leaves this process host.
    with HTTPServer(("127.0.0.1", 0), OfflineDownload) as server, \
            TemporaryDirectory(prefix="mybiz-offline-ddd-") as directory:
        server.timeout = 3
        thread = Thread(target=server.handle_request, daemon=True)
        thread.start()
        path = Path(directory) / filename
        client = build_opener(ProxyHandler({}))
        try:
            with client.open(f"http://127.0.0.1:{server.server_port}/sample", timeout=3) as response:
                if response.status != 200 or any(response.headers.get(k) != v for k, v in headers.items()):
                    raise ValueError("Synthetic download response does not match the file contract")
                with path.open("xb") as target:
                    target.write(response.read(len(payload) + 1))
        finally:
            thread.join(timeout=4)
        transferred = path.read_bytes()
        if sha256(transferred).digest() != sha256(payload).digest():
            raise ValueError("Local transfer changed the bytes")
        verify(parse_without_doctype(transferred, parser()))
    return filename, len(payload)


def check_settlement_wire_characterization(schema):
    # XSD 11 gives both branches the same nillable decimal type. Establish
    # what the validator accepts without choosing a production wire rule.
    test = TestCase()
    cases = (
        ("228.00", None), ("228.00", "0.00"), (None, "-172.00"),
        (None, "172.00"), ("0.00", "0.00"), (None, None),
        ("228.00", "-172.00"),  # Both branches cannot describe one settlement.
    )
    for supplement, excess in cases:
        doc = fixture(False)
        part = at(doc, "d:body/d:DDD_DDD/d:Att01n")
        for code, amount in (("E810", "728.00"), ("E840", supplement), ("E850", excess)):
            item = at(part, "d:" + code)
            if amount is None:
                item.set(f"{{{XSI}}}nil", "true")
            else:
                item.attrib.pop(f"{{{XSI}}}nil", None)
            item.text = amount
        schema.assertValid(parse_without_doctype(xml.tostring(doc), parser()))

    for invalid in ("-172.001", "-172,00", "-1.72E2"):
        doc = fixture(False)
        item = at(doc, "d:body/d:DDD_DDD/d:Att01n/d:E850")
        item.attrib.pop(f"{{{XSI}}}nil")
        item.text = invalid
        with test.assertRaises(xml.DocumentInvalid):
            schema.assertValid(doc)


def check_two_employer_round_trip(schema):
    # Fixed independent figures, not taken from a real employer or ledger.
    # Annex C disclosures are a subset of revenue (and never salary).
    doc = fixture(False)
    form = at(doc, "d:body/d:DDD_DDD")
    part = at(form, "d:Att01n")
    for item in part:
        amount = CALCULATED_FIELDS.get(xml.QName(item).localname)
        item.attrib.clear()
        if amount is None:
            item.set(f"{{{XSI}}}nil", "true")
        item.text = amount
    flag = at(form, "d:EnclosedAtt16")
    flag.text = "true"
    annex = xml.Element(f"{{{F}}}Att16")
    flag.addnext(annex)
    table = child(annex, "Table")
    employer_rows = (("MYBIZ FIKTIVNI DELODAJALEC A", "10000001", "1200.00"),
                     ("MYBIZ FIKTIVNI DELODAJALEC B", "10000002", "600.00"))
    for name, tax, amount in employer_rows:
        row = child(table, "RowData")
        for code, value in (("RelatedPersonName", name), ("TaxNo", tax), ("RelationType", "C"), ("E10", amount)):
            child(row, code, value)
    for code, amount in (("E10RelationTypeASum", "0.00"), ("E10RelationTypeBSum", "0.00"),
                         ("E10RelationTypeCSum", "1800.00"), ("E10Sum", "1800.00")):
        child(annex, code, amount)

    def verify(candidate):
        schema.assertValid(candidate)
        verify_probe_envelope(candidate, with_annex=True)
        verify_part_vi(candidate, CALCULATED_FIELDS)
        restored = at(candidate, "d:body/d:DDD_DDD/d:Att16")
        rows = [tuple(at(row, "d:"+key).text for key in ("RelatedPersonName", "TaxNo", "E10"))
                for row in at(restored, "d:Table")]
        if tuple(rows) != employer_rows or any(at(row, "d:RelationType").text != "C" for row in at(restored, "d:Table")):
            raise ValueError("Both fictional employers must be separate Annex C rows")
        if tuple(at(restored, "d:"+key).text for key in ("E10RelationTypeASum", "E10RelationTypeBSum",
                                                       "E10RelationTypeCSum", "E10Sum")) != ("0.00", "0.00", "1800.00", "1800.00"):
            raise ValueError("Annex C subtotal does not match the reviewed fictional employers")

    round_trip(doc, verify, "MYBIZ-SYNTHETIC-DO-NOT-FILE-DDD-DDD-2026-TWO-EMPLOYERS.xml")
    wrong = parse_without_doctype(xml.tostring(doc), parser())
    at(wrong, "d:body/d:DDD_DDD/d:Att01n/d:E10").text = "16200.00"
    schema.assertValid(wrong)  # schema validity cannot detect duplicating disclosures as revenue
    with TestCase().assertRaises(ValueError):
        verify(wrong)


def run_checks(schema):
    test = TestCase()
    check_settlement_wire_characterization(schema)
    check_two_employer_round_trip(schema)
    for annex in (False, True):
        # Parse serialization too, to validate the actual namespace and wire shape.
        doc = parse_without_doctype(xml.tostring(fixture(annex)), parser())
        schema.assertValid(doc)

    money = "d:body/d:DDD_DDD/d:Att01n/d:E830"
    doc = fixture()
    at(doc, money).text = "900.001"
    with test.assertRaises(xml.DocumentInvalid):
        schema.assertValid(doc)
    at(doc, money).text = "900.010"  # decimal value has only two significant fractional digits
    schema.assertValid(doc)
    period = "d:body/d:DDD_DDD/d:PeriodStart"
    at(doc, period).text = "2026-01-01"
    with test.assertRaises(xml.DocumentInvalid):
        schema.assertValid(doc)
    at(doc, period).text = "2026-01-01T00:00:00"

    label = at(doc, "d:body/d:DDD_DDD/d:Att16/d:Table/d:RowData/d:RelatedPersonName")
    label.text = "Ž" * 92 + "😂"
    schema.assertValid(parse_without_doctype(xml.tostring(doc), parser()))
    label.text += "A"
    with test.assertRaises(xml.DocumentInvalid):
        schema.assertValid(parse_without_doctype(xml.tostring(doc), parser()))
    label.text = "MYBIZ FICTIONAL COUNTERPARTY"

    at(doc, "d:body/d:DDD_DDD/d:Att16/d:Table/d:RowData/d:RelationType").text = "D"
    with test.assertRaises(xml.DocumentInvalid):
        schema.assertValid(doc)

    doc = fixture()
    at(doc, money).getparent().remove(at(doc, money))
    with test.assertRaises(xml.DocumentInvalid):
        schema.assertValid(doc)

    # A passing XSD check cannot attest the reporting year, amounts, or filing.
    doc = fixture()
    at(doc, period).text = "2027-01-01T00:00:00"
    at(doc, "d:body/d:DDD_DDD/d:PeriodEnd").text = "2027-12-31T00:00:00"
    at(doc, "d:body/d:DDD_DDD/d:Att01n/d:E840").text = "1.00"
    schema.assertValid(doc)

    valid_capture = {"fixture": "MYBIZ_DDD_FICTIONAL_REVIEW_2026", "revision": 2, "amounts": CAPTURE_FIELDS}
    test.assertEqual(check_capture(schema, json.dumps(valid_capture)), CAPTURE_FIELDS)

    # Prove the later synthetic start survives transport without borrowing the
    # full-year arithmetic or claiming that the authority accepts this return.
    short = capture_doc(json.dumps(valid_capture), short_period=True)

    def verify_short(candidate):
        verify_capture_document(schema, candidate, CAPTURE_FIELDS, short_period=True)
        test.assertEqual(at(candidate, "d:body/d:DDD_DDD/d:PeriodStart").text, "2026-02-01T00:00:00")
        test.assertEqual(at(candidate, "d:body/d:DDD_DDD/d:PeriodEnd").text, "2026-12-31T00:00:00")

    round_trip(short, verify_short, "MYBIZ-SYNTHETIC-DO-NOT-FILE-SHORT-2026.xml")
    with test.assertRaises(ValueError):
        verify_capture_document(schema, short, CAPTURE_FIELDS)
    full = capture_doc(json.dumps(valid_capture))
    with test.assertRaises(ValueError):
        verify_short(full)
    for field, altered in (("PeriodStart", "2026-02-02T00:00:00"), ("PeriodEnd", "2026-12-30T00:00:00")):
        wrong = capture_doc(json.dumps(valid_capture), short_period=True)
        at(wrong, "d:body/d:DDD_DDD/d:" + field).text = altered
        schema.assertValid(wrong)
        with test.assertRaises(ValueError):
            verify_short(wrong)
    for wrong in (
        {**valid_capture, "revision": True}, {**valid_capture, "revision": 3},
        {**valid_capture, "taxpayer": "Do not accept identities"},
        {**valid_capture, "amounts": {**CAPTURE_FIELDS, "E830": "12.50"}},
        {**valid_capture, "amounts": {**CAPTURE_FIELDS, "E830": "0"}},
        {**valid_capture, "amounts": {k:v for k,v in CAPTURE_FIELDS.items() if k != "E830"}},
        {**valid_capture, "amounts": {**CAPTURE_FIELDS, "E810": "0.00"}},
    ):
        with test.assertRaises(ValueError):
            check_capture(schema, json.dumps(wrong))
    with test.assertRaises(ValueError):
        check_capture(schema, json.dumps(valid_capture)[:-1] + ', "revision": 2}')

    valid_calculated = {"fixture": "MYBIZ_DDD_FICTIONAL_CALCULATION_2026", "revision": 4,
                        "amounts": CALCULATED_FIELDS, "annex16": "NONE"}
    test.assertEqual(check_capture(schema, json.dumps(valid_calculated), calculated=True), CALCULATED_FIELDS)
    with test.assertRaises(ValueError):
        capture_doc(json.dumps(valid_calculated), calculated=True, short_period=True)
    for wrong_amounts in ({**CALCULATED_FIELDS, "E840": "228.00"},
                          {**CALCULATED_FIELDS, "E780": "729.00"},
                          {**CALCULATED_FIELDS, "E830": "917.00"}):
        with test.assertRaises(ValueError):
            check_capture(schema, json.dumps({**valid_calculated, "amounts": wrong_amounts}), calculated=True)
    with test.assertRaises(ValueError):
        check_capture(schema, json.dumps(valid_capture), calculated=True)
    for declaration in (None, "DECLARED", ""):
        with test.assertRaises(ValueError):
            rehearse_local_download(schema, json.dumps({**valid_calculated, "annex16": declaration}))
    _, no_annex_size = rehearse_local_download(schema, json.dumps(valid_calculated))
    part = at(capture_doc(json.dumps(valid_calculated), calculated=True), "d:body/d:DDD_DDD/d:Att01n")
    at(part,"d:E830").text = "917.00"
    with test.assertRaises(ValueError):
        bad_part=xml.Element(f"{{{F}}}Att01n", nsmap={None:F, "xsi":XSI})
        bad_part.extend(list(part))
        rehearse_local_download(schema, json.dumps(valid_calculated), part_vi_fragment=xml.tostring(bad_part))

    annex_fixture = {"fixture": "MYBIZ_DDD_FICTIONAL_ANNEX16_2026", "revision": 5,
                     "rows": ANNEX_ROWS, "totals": {"A":"0.10","B":"0.20","C":"100.01","all":"100.31"}}
    def fresh_annex():
        return parse_without_doctype(xml.tostring(build_annex_capture(json.dumps(annex_fixture),
                    json.dumps(valid_calculated)),encoding="UTF-8"),parser())
    verify_annex_document(schema, fresh_annex())
    name, size = rehearse_local_download(schema, json.dumps(valid_calculated), json.dumps(annex_fixture))
    test.assertEqual(name, "MYBIZ-SYNTHETIC-DO-NOT-FILE-DDD-DDD-2026.xml")
    test.assertGreater(no_annex_size, 1000)
    test.assertGreater(size, no_annex_size)
    for where, value in (
        (lambda doc: doc.find(f"{{{EDP}}}Header/{{{EDP}}}taxpayer/{{{EDP}}}name"), "UNVERIFIED TEST SUBJECT"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:PeriodStart"), "2026-02-01T00:00:00"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:ProgramSignature"), "UNVERIFIED SIGNATURE LABEL"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:TaxSubjectExt/d:Resident"), "false"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:SocialSecurityType2"), "false"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:AssessmentOfTaxStatus/d:IsAssessmentOfTaxRegular"), "false"),
        (lambda doc: at(doc, "d:body/d:DDD_DDD/d:EnclosedAtt03"), "true"),
    ):
        wrong = fresh_annex()
        where(wrong).text = value
        schema.assertValid(wrong)
        with test.assertRaises(ValueError):
            verify_annex_document(schema, wrong)
    for path, corrupted in (("d:Att16/d:E10Sum","100.30"), ("d:Att01n/d:E10","14500.31"),
                            ("d:EnclosedAtt16","false"), ("d:Att16/d:Table/d:RowData/d:RelationType","C")):
        wrong = fresh_annex()
        at(wrong,"d:body/d:DDD_DDD/"+path).text = corrupted
        schema.assertValid(wrong)  # structure alone accepts these inconsistencies
        with test.assertRaises(ValueError):
            verify_annex_document(schema,wrong)
    wrong = fresh_annex()
    at(wrong, "d:body/d:DDD_DDD/d:Att01n/d:E850").set(f"{{{XSI}}}nil", "1")
    schema.assertValid(wrong)  # equivalent XSD boolean, not the pinned test representation
    with test.assertRaises(ValueError):
        verify_annex_document(schema, wrong)
    with test.assertRaises(ValueError):
        build_annex_capture(json.dumps({**annex_fixture,"rows":[ANNEX_ROWS[0]]*3}),json.dumps(valid_calculated))

    with test.assertRaises(ValueError):
        parse_without_doctype(b'<!DOCTYPE sample><sample/>', parser())
    with test.assertRaises(OSError):
        PinnedDependency(b"").resolve("https://example.invalid/unreviewed.xsd", None, None)


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("cache", type=Path, help="directory with the two byte-exact official XSDs")
    args.add_argument("--captured-fixture", type=Path, help="exact synthetic handoff from the rollback-only Java test")
    args.add_argument("--calculated-fixture", type=Path, help="exact synthetic calculation from the rollback-only Java test")
    args.add_argument("--annex-fixture", type=Path, help="exact fictional Annex 16 from the rollback-only Java test")
    args.add_argument("--annex-fragment", type=Path, help="Java-serialized Annex 16 from the same rollback-only test")
    args.add_argument("--part-vi-fragment", type=Path, help="Java-serialized Part VI from the same rollback-only test")
    config = args.parse_args()
    if config.part_vi_fragment is not None and config.calculated_fixture is None:
        args.error("--part-vi-fragment requires --calculated-fixture")
    if config.annex_fragment is not None and config.annex_fixture is None:
        args.error("--annex-fragment requires --annex-fixture")
    schema = schema_from_cache(config.cache)
    run_checks(schema)
    if config.captured_fixture is not None:
        with config.captured_fixture.open("rb") as source:
            check_capture(schema, source.read(1025))
        print("DDD v11: frozen synthetic amounts survived XML serialization; all other Part VI amounts remain nil.")
    part_fragment = None
    if config.part_vi_fragment is not None:
        with config.part_vi_fragment.open("rb") as source:
            part_fragment = source.read(4097)
    if config.calculated_fixture is not None:
        with config.calculated_fixture.open("rb") as source:
            rehearse_local_download(schema, source.read(1025), part_vi_fragment=part_fragment)
        if part_fragment is not None:
            print("DDD v11: Java Part VI matched the independent fixture before and after the synthetic download.")
        print("DDD v11: temporary synthetic XML without Annex 16 matched the saved explicit NONE finding and exact Part VI.")
    if config.annex_fixture is not None:
        if config.calculated_fixture is None:
            args.error("--annex-fixture requires --calculated-fixture")
        with config.annex_fixture.open("rb") as annex, config.calculated_fixture.open("rb") as calculated:
            fragment = None
            if config.annex_fragment is not None:
                with config.annex_fragment.open("rb") as source:
                    fragment = source.read(4097)
            rehearse_local_download(schema, calculated.read(1025), annex.read(1025), fragment, part_fragment)
        if config.annex_fragment is not None:
            print("DDD v11: Java Annex 16 matched the independent fixture and passed schema validation in the downloaded sample.")
        print("DDD v11: a temporary synthetic XML file round-tripped with exact Part VI and Annex 16; no file retained or uploaded.")
    print("DDD v11: synthetic structure, negative cases and offline dependency pin passed.")
