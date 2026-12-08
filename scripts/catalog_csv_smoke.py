"""Catalog CSV checks against an authenticated, disposable application."""
from concurrent.futures import ThreadPoolExecutor
import csv
import io
from uuid import uuid4

HEADER = ["code", "name", "description", "category", "unit", "price_eur", "discount_pct", "active"]

def csv_bytes(*rows, extended=False):
    out = io.StringIO(newline="")
    writer = csv.writer(out)
    writer.writerow(HEADER+["vat_rate_code"] if extended else HEADER)
    writer.writerows(rows)
    return out.getvalue().encode()

def verify_catalog_csv(req, api, other_org, unit_id, existing_code):
    root = api + "/catalog-csv"
    foreign = f"/api/v1/organizations/{other_org}/catalog-csv"
    unit = unit_id[:8]
    category = "Vzorec, skupina Č"
    category_url=api+"/categories/"+str(uuid4())
    req(category_url, 200, "PUT", {"name":category,"active":True}, csrf=True)
    tag = "CSV-" + uuid4().hex[:8]
    first = [tag, "=Vzorčna storitev", 'Večvrstični, "opis"\nDruga vrstica', category, unit, "999999999999.9999", "7.13", "true"]
    second = [tag+"-2", "'Oznaka", "Običajno", "", unit, "0.0012", "0", "false"]

    def preview(payload, status=200, target=root, token=True):
        return req(target+"/preview", status, "POST", payload, csrf=token, csv_body=True)

    def commit(payload, token, status):
        return req(root+"/import", status, "POST", payload, csrf=True, csv_body=True, extra_headers={"X-MyBiz-Catalog-Preview":token})

    req(foreign,403)
    preview(csv_bytes(first),403,foreign)
    preview(csv_bytes(first),403,token=False)
    preview(b"x"*(512*1024+1),413)
    for payload, expected in [(b"", "HEADER"), (b"\xff", "UTF8"), (b"a,b\n", "COLUMNS"),
                              (csv_bytes()+b'"malformed', "QUOTING"), (csv_bytes(), "EMPTY"),
                              (csv_bytes(*([first]*501)), "LIMIT")]:
        result = preview(payload)
        assert not result["token"] and result["issues"][0]["code"] == expected, result
    for pos,value,key in [(0,existing_code,"EXISTS"),(3,"Missing","CATEGORY"),(4,"Missing","UNIT"),
                          (5,"1e2","DATA"),(6,"100.01","DATA"),(7,"TRUE","DATA")]:
        invalid=first.copy()
        invalid[pos]=value
        result=preview(csv_bytes(invalid))
        assert not result["token"] and result["issues"]==[{"row":2,"code":key}], result
    result=preview(csv_bytes(first,first,second))
    assert not result["token"] and result["issues"]==[{"row":3,"code":"DUPLICATE"}]
    commit(csv_bytes(first,first,second), "0"*64, 409)
    payload=csv_bytes(first,second)
    result=preview(payload)
    assert not result["issues"] and len(result["token"])==64 and len(result["rows"])==2
    assert result["rows"][0]["price"]=="999999999999.9999"
    assert not any(row["code"]==tag for row in req(api+"/products"))
    commit(csv_bytes(second),result["token"],409)
    req(category_url, 200, "PUT", {"name":category+" renamed","active":True}, csrf=True)
    commit(payload,result["token"],409)
    assert not any(row["code"]==tag for row in req(api+"/products"))
    req(category_url, 200, "PUT", {"name":category,"active":True}, csrf=True)
    result=preview(payload)


    def concurrent():
        # Both requests use the same validated plan. Exactly one is permitted to insert.
        return req(root+"/import", (200,409), "POST", payload, csrf=True, csv_body=True,
                   extra_headers={"X-MyBiz-Catalog-Preview":result["token"]})
    with ThreadPoolExecutor(max_workers=2) as worker:
        results=list(worker.map(lambda _:concurrent(),range(2)))
    assert results.count({"created":2})==1 and results.count(None)==1, results
    products={row["code"]:row for row in req(api+"/products")}
    record=products[tag]
    assert record["price_text"]=="999999999999.9999" and record["description"]==first[2]
    assert record["name"]==first[1] and record["active"]
    assert products[tag+"-2"]["name"]==second[1] and not products[tag+"-2"]["active"]
    assert len(req(api+"/products/"+record["id"]+"/prices"))==1
    exported={row["code"]:row for row in csv.DictReader(io.StringIO(req(root).decode("utf-8-sig"),newline=""))}
    assert exported[tag]["name"]=="'=Vzorčna storitev" and exported[tag]["description"]==first[2]
    assert exported[tag+"-2"]["name"]=="''Oznaka" and exported[tag]["price_eur"]==first[5]
    assert list(csv.reader(io.StringIO(req(root+"/template").decode("utf-8-sig"))))==[HEADER+["vat_rate_code"]]
    tax_row=first.copy()
    tax_row[0]=tag+"-VAT"
    invalid=preview(csv_bytes(tax_row+["FAKE_RATE"],extended=True))
    assert invalid["issues"]==[{"row":2,"code":"DATA"}] and not invalid["token"], invalid
    rated=csv_bytes(tax_row+["REDUCED_9_5"],extended=True)
    rated_plan=preview(rated)
    assert rated_plan["rows"][0]["vatRateCode"]=="REDUCED_9_5"
    assert commit(rated,rated_plan["token"],200)=={"created":1}
    again={row["code"]:row for row in csv.DictReader(io.StringIO(req(root).decode("utf-8-sig"),newline=""))}
    assert again[tax_row[0]]["vat_rate_code"]=="REDUCED_9_5" and again[tag]["vat_rate_code"]=="", again
    # The MyBiz escape is reversible when used as a catalog file rather than evaluated.
    restored=[exported[tag][field] for field in HEADER]
    restored[0]=tag+"-COPY"
    replay=preview(csv_bytes(restored))
    assert replay["rows"][0]["name"]==first[1] and replay["token"]
    print("Catalog CSV passed: bounded UTF-8, strict quoting, preview, scope, formula-safe round trip, exact cents and atomic concurrent import")
