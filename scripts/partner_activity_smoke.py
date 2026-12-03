"""Scoped partner history tests using only synthetic ledger rows."""
from uuid import uuid4

def verify_partner_activity(req, api, other_org, buyer, invoice, quote, contract, expense, test_receipt):
    root=api+"/partners/"+buyer+"/activity"
    req(f"/api/v1/organizations/{other_org}/partners/{buyer}/activity?kind=INVOICE",403)
    req(api+"/partners/"+str(uuid4())+"/activity?kind=INVOICE",404)
    req(root+"?kind=INVOICE&page=-1",400)
    req(root+"?kind=OTHER",400)
    for kind,ref,state in (("INVOICE",invoice,"DRAFT"),("QUOTE",quote,"CONVERTED"),("CONTRACT",contract,"ENDED")):
        row=next(x for x in req(root+"?kind="+kind)["rows"] if x["id"]==ref)
        assert row["status"]==state and row["amount"] is not None, (kind,row)
    receipt_rows=req(root+"?kind=RECEIPT")["rows"]
    assert any(r["status"]=="REVERSED" for r in receipt_rows)
    receipt=next(r for r in receipt_rows if r["amount"]=="7.89" and r["status"]=="RECORDED")
    if test_receipt:
        assert any(r["id"]==test_receipt and r["status"]=="TEST_REVERSED" for r in receipt_rows)
        assert any(r["status"]=="TEST" for r in req(root+"?kind=INVOICE")["rows"])
    else:
        assert all(not r["status"].startswith("TEST") for r in receipt_rows)
    assert req(root+"?kind=EXPENSE")["rows"]==[]
    view=req(api+"/expenses/"+expense)
    supplier=view["supplier_id"]
    row=next(x for x in req(api+"/partners/"+supplier+"/activity?kind=EXPENSE")["rows"] if x["id"]==expense)
    assert row["status"]=="ARCHIVED" and row["label"]=="SUP-011"
    assert req(api+"/partners/"+supplier+"/activity?kind=INVOICE")["rows"]==[]

    separate=str(uuid4())
    path=api+"/partners/"+separate
    profile={"name":"Synthetic separate linked records","kind":"CUSTOMER","country":"SI",
             "paymentDays":15,"discount":"0","active":True}
    req(path,200,"PUT",profile,csrf=True)
    records={str(uuid4()) for _ in range(21)}
    for entry in records:
        req(api+"/finance/receipts/"+entry,200,"PUT",{"mode":"OFFICIAL","partnerId":separate,
            "paidOn":"2000-01-01","amount":"0.05","currency":"EUR","allocations":[]},csrf=True)
    req(path,200,"PUT",{**profile,"active":False},csrf=True)
    first=req(path+"/activity?kind=RECEIPT")
    second=req(path+"/activity?kind=RECEIPT&page=1")
    assert len(first["rows"])==20 and first["hasNext"] and len(second["rows"])==1 and not second["hasNext"]
    assert {row["id"] for row in first["rows"]+second["rows"]}==records
    assert not records.intersection(r["id"] for r in req(root+"?kind=RECEIPT")["rows"])
    print("Partner records passed: exact scoped links, pagination, archived partner, separate TEST ledger, empty and missing")
    return {"buyer":buyer,"supplier":supplier,"invoice":invoice,"quote":quote,"contract":contract,"receipt":receipt["id"],"expense":expense}
