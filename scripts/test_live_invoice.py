"""Run only against a disposable MyBiz instance and isolated database."""
def verify_live_invoice(req,api):
    from concurrent.futures import ThreadPoolExecutor
    from datetime import datetime, timedelta
    from pathlib import Path
    from zoneinfo import ZoneInfo
    import os, shutil, subprocess
    from uuid import uuid4

    vat=api+"/invoice-settings/vat-status"
    today=datetime.now(ZoneInfo("Europe/Ljubljana")).date()
    yesterday=today-timedelta(days=1)
    end=today+timedelta(days=10)
    issuer={"legalName":"Synthetic issuer for live-flow rehearsal","address":"Vzorčna ulica 1",
        "postalCode":"1000","city":"Ljubljana","taxNumber":"12345678","iban":"SI56191000000123438"}
    req(api,200,"PUT",issuer,csrf=True)
    buyer=str(uuid4())
    req(api+"/partners/"+buyer,200,"PUT",{"name":"Synthetic buyer for live-flow rehearsal","kind":"CUSTOMER",
        "active":True,"country":"SI","address":"Vzorčna ulica 2","postalCode":"1000","city":"Ljubljana",
        "paymentDays":10,"discount":"0"},csrf=True)
    old=req(vat)
    req(vat,200,"PUT",{"expectedRevision":old["revision"],"status":"SI_SMALL_BUSINESS_EXEMPT",
        "validFrom":yesterday.isoformat(),"validThrough":end.isoformat(),"attested":True},csrf=True)
    def create(standard=False):
        ident=str(uuid4())
        p=api+"/invoice-drafts/"+ident
        args={"version":0,"partnerId":buyer,"invoiceDate":today.isoformat(),"dueDate":end.isoformat(),
            "serviceDate":today.isoformat(),"serviceStartDate":yesterday.isoformat(),"notes":"Synthetic smoke",
            "documentDiscount":"0","pricesIncludeVat":True,
            "lines":[{"description":"Completed software service","unit":"h","quantity":"1","price":"100","discount":"0"}]}
        if standard:
            args["lines"]=[
                {**args["lines"][0],"price":"122","vatRateCode":"STANDARD_22"},
                {**args["lines"][0],"price":"109.50","vatRateCode":"REDUCED_9_5"},
                {**args["lines"][0],"price":"105","vatRateCode":"SUPER_REDUCED_5"}]
        req(p,200,"PUT",args,csrf=True)
        return p,api+"/booked-invoices/"+ident,args

    path,booked,args=create()
    # A default rate on a reusable service cannot override genuine issuer exemption.
    args["lines"][0]["vatRateCode"]="STANDARD_22"
    req(path,200,"PUT",{**args,"version":1},csrf=True)
    req(booked+"/pdf",404)
    req(path+"/draft-pdf?version=2&locale=en")
    assert not req(path).get("official_issued")
    review=req(path+"/official-preview?version=2")
    payload={"version":2,"reviewFingerprint":review["reviewFingerprint"],"acknowledged":True,"language":"en"}
    req(booked+"/issue",403,"POST",payload)
    req(booked+"/issue",409,"POST",{**payload,"reviewFingerprint":"0"*64},csrf=True)
    def issue(_):return req(booked+"/issue",200,"POST",payload,csrf=True)
    with ThreadPoolExecutor(max_workers=2) as pool:
        a,b=list(pool.map(issue,range(2)))
    assert a==b and a["number"].startswith(str(today.year)+"-") and "TEST" not in a["number"]
    original=req(booked+"/pdf")
    assert req(path)["official_issued"] and not req(path)["test_issuance"]
    req(path,409,"PUT",{**args,"version":2},csrf=True)
    assert req(booked)["originalPdf"] is True
    assert req(booked)["vatBreakdown"]==[
        {"code":"SMALL_BUSINESS_EXEMPT","rate":None,"net":"100.00","vat":"0.00","gross":"100.00"}]
    assert req(booked)["reference"]==a["number"]
    assert req(booked)["serviceStartOn"]==yesterday.isoformat()
    req(api,200,"PUT",{**issuer,"legalName":"Changed synthetic issuer"},csrf=True)
    assert req(booked+"/pdf")==original
    req(booked+"/issue",409,"POST",{**payload,"language":"sl"},csrf=True)
    if shutil.which("pdftotext"):
        txt=subprocess.check_output(["pdftotext","-","-"],input=original).decode()
        assert a["number"] in txt and "bank transfer" in txt and "Article 94" in txt,txt
        assert "TEST" not in txt and "DRAFT" not in txt and "Not a valid invoice" not in txt,txt

    fixture=os.environ.get("VAT_SYNTHETIC_INDEX")
    if fixture or os.environ.get("MYBIZ_LIVE_INVOICE_SMOKE")=="true":
        index_data="12345678\t87654321\tSynthetic VAT issuer\tTest street 1\t1000\tLjubljana\tIDENTIFIED\n"
        if fixture:
            Path(fixture).write_text(index_data)
        else:
            subprocess.run(["docker","compose","exec","-T","backend","sh","-ec","cat > /app/partner-directory/index.tsv"],input=index_data.encode(),check=True)
        wrong,wrong_book,_=create()
        req(wrong+"/official-preview?version=1",409)
        assert req(wrong+"/issue-readiness")["activationBlocks"]==["VAT_STATUS_EXEMPT_CONFLICT"]
        req(wrong_book+"/issue",409,"POST",{"version":1,"reviewFingerprint":"0"*64,"acknowledged":True,"language":"en"},csrf=True)
        assert not req(wrong).get("official_issued")
        cur=req(vat)
        req(vat,200,"PUT",{"expectedRevision":cur["revision"],"status":"UNCONFIRMED"},csrf=True)
        rates=req(api+"/invoice-settings/vat-rates")
        assert rates["issuerVatMode"]=="REGISTERED" and rates["rates"]==[
            {"code":"STANDARD_22","percent":"22"},{"code":"REDUCED_9_5","percent":"9.5"},
            {"code":"SUPER_REDUCED_5","percent":"5"},{"code":"SMALL_BUSINESS_EXEMPT","percent":None}]
        incomplete,_,incomplete_args=create()
        incomplete_args["lines"].append({**incomplete_args["lines"][0],"vatRateCode":"STANDARD_22"})
        assert req(incomplete,200,"PUT",{**incomplete_args,"version":1},csrf=True)["total"]=="200.00"
        req(incomplete+"/draft-pdf?version=2&locale=en")
        assert req(incomplete+"/issue-readiness")["activationBlocks"]==["VAT_STATUS_LINE_RATE_MISSING"]
        req(incomplete+"/official-preview?version=2",409)
        assert req(vat)["fursStatus"]=="IDENTIFIED" # no manual verification or settings action
        p,book,registered=create(True)
        discounted,_,discount_args=create(True)
        discount_args["lines"] += [{**discount_args["lines"][0],"price":"0.01"}]*2
        discount_args["documentDiscount"]="10"
        req(discounted,200,"PUT",{**discount_args,"version":1},csrf=True)
        discount_preview=req(discounted+"/official-preview?version=2")
        from decimal import Decimal
        def sum_key(key):
            return sum(Decimal(row[key]) for row in discount_preview["vatBreakdown"])
        assert sum_key("gross")==Decimal(discount_preview["total"])==Decimal("302.87")
        assert sum_key("net")+sum_key("vat")==sum_key("gross")
        rev=req(p+"/official-preview?version=1")
        issued=req(book+"/issue",200,"POST",{"version":1,"reviewFingerprint":rev["reviewFingerprint"],"acknowledged":True,"language":"en"},csrf=True)
        assert int(issued["number"].split("-")[1])==int(a["number"].split("-")[1])+1
        data=req(book)
        assert data["netTotal"]=="300.00" and data["vatAmount"]=="36.50" and data["total"]=="336.50",data
        assert [(row["rate"],row["net"],row["vat"],row["gross"]) for row in data["vatBreakdown"]]==[
            ("22","100.00","22.00","122.00"),("9.5","100.00","9.50","109.50"),("5","100.00","5.00","105.00")],data
        content=req(book+"/pdf")
        if shutil.which("pdftotext"):
            txt=subprocess.check_output(["pdftotext","-","-"],input=content).decode()
            assert all(x in txt for x in ("100.00","22.00","122.00","SI12345678","9.50","5.00","336.50")) and "Article 94" not in txt
        from live_annual_report_smoke import verify_live_annual_report
        verify_live_annual_report(req,api,today.year,today.month,booked,book)
    # Separate exempt invoice: partial credits allocate the original cent exactly,
    # and a prior real receipt remains visible as an overpayment, never a refund.
    if fixture or os.environ.get("MYBIZ_LIVE_INVOICE_SMOKE")=="true":
        if fixture: Path(fixture).write_text("")
        else: subprocess.run(["docker","compose","exec","-T","backend","sh","-ec","rm -f /app/partner-directory/index.tsv"],check=True)
    state=req(vat)
    req(vat,200,"PUT",{"expectedRevision":state["revision"],"status":"SI_SMALL_BUSINESS_EXEMPT",
        "validFrom":yesterday.isoformat(),"validThrough":end.isoformat(),"attested":True},csrf=True)
    p,book,credit_source_args=create()
    credit_source_args["lines"][0]["price"]="1.55"
    req(p,200,"PUT",{**credit_source_args,"version":1},csrf=True)
    rev=req(p+"/official-preview?version=2")
    req(book+"/issue",200,"POST",{"version":2,"reviewFingerprint":rev["reviewFingerprint"],"acknowledged":True,"language":"en"},csrf=True)
    invoice_id=book.rsplit("/",1)[1]
    source_pdf=req(book+"/pdf")
    receipt=api+"/finance/receipts/"+str(uuid4())
    req(receipt,200,"PUT",{"mode":"OFFICIAL","partnerId":buyer,"paidOn":today.isoformat(),"currency":"EUR",
        "amount":"1.00","note":"","allocations":[{"invoiceId":invoice_id,"amount":"1.00"}]},csrf=True)
    credits=api+"/credit-note-drafts"
    paths=[credits+"/"+str(uuid4()) for _ in range(2)]
    draft={"version":0,"mode":"OFFICIAL","sourceId":invoice_id,"reason":"Synthetic correction",
        "lines":[{"position":0,"quantity":"0.5"}]}
    for credit in paths:req(credit,200,"PUT",draft,csrf=True)
    first,second=[req(credit+"/issue-preview?version=1") for credit in paths]
    assert first["data"]["total"]=="0.78" and second["data"]["total"]=="0.78"
    command={"version":1,"fingerprint":first["fingerprint"],"language":"en"}
    req(paths[0]+"/issue",403,"POST",command)
    def post(_):return req(paths[0]+"/issue",200,"POST",command,csrf=True)
    with ThreadPoolExecutor(max_workers=2) as pool:
        a,b=list(pool.map(post,range(2)))
    assert a==b and a["number"].startswith("CN-")
    pdf=req(paths[0]+"/pdf")
    assert req(paths[0]+"/issue",200,"POST",command,csrf=True)==a and req(paths[0]+"/pdf")==pdf
    req(paths[0],409,"PUT",{**draft,"version":1},csrf=True)
    req(paths[1]+"/issue",409,"POST",{"version":1,"fingerprint":second["fingerprint"],"language":"en"},csrf=True)
    second=req(paths[1]+"/issue-preview?version=1")
    assert second["data"]["total"]=="0.77"
    req(paths[1]+"/issue",200,"POST",{"version":1,"fingerprint":second["fingerprint"],"language":"en"},csrf=True)
    balance=req(api+"/finance/receivables/"+invoice_id)
    assert balance["outstanding"]=="0.00" and balance["paid"]=="1.00" and balance["credited"]=="1.55" and balance["overpayment"]=="1.00",balance
    assert req(book+"/pdf")==source_pdf and req(receipt)["amount"]=="1.00"
    report=api+"/reports/annual"
    entries=req(report+f"/issued?year={today.year}")["rows"]
    credit_ids={path.rsplit("/",1)[1] for path in paths}
    posted={row["id"]:row for row in entries if row["id"] in credit_ids}
    assert sorted(row["grossTotal"] for row in posted.values())==["-0.77","-0.78"]
    assert all(row["kind"]=="CREDIT_NOTE" for row in posted.values())
    candidates=req(api+f"/tax/annual-review/{today.year}/revenue-candidates?q=CN-")["rows"]
    assert {row["id"] for row in candidates if row["kind"]=="CREDIT_NOTE"}==credit_ids
    req("/api/v1/organizations/"+str(uuid4())+"/credit-note-drafts/"+paths[0].rsplit("/",1)[1]+"/pdf",403)
    excess=credits+"/"+str(uuid4())
    req(excess,200,"PUT",draft,csrf=True)
    req(excess+"/issue-preview?version=1",409)
    if shutil.which("pdftotext"):
        txt=subprocess.check_output(["pdftotext","-","-"],input=pdf).decode()
        assert a["number"] in txt and "CREDIT NOTE" in txt and "0.78" in txt and "SAMPLE" not in txt
    print("Live invoice and credit paths verified: immutable PDFs, locked cumulative credit amounts, unchanged received cash and overpayment.")
