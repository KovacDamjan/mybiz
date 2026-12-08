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
            "documentDiscount":"0","domesticStandardVat":standard,
            "lines":[{"description":"Completed software service","unit":"h","quantity":"1","price":"100","discount":"0"}]}
        req(p,200,"PUT",args,csrf=True)
        return p,api+"/booked-invoices/"+ident,args

    path,booked,args=create()
    req(booked+"/pdf",404)
    req(path+"/draft-pdf?version=1&locale=en")
    assert not req(path).get("official_issued")
    review=req(path+"/official-preview?version=1")
    payload={"version":1,"reviewFingerprint":review["reviewFingerprint"],"acknowledged":True,"language":"en"}
    req(booked+"/issue",403,"POST",payload)
    req(booked+"/issue",409,"POST",{**payload,"reviewFingerprint":"0"*64},csrf=True)
    def issue(_):return req(booked+"/issue",200,"POST",payload,csrf=True)
    with ThreadPoolExecutor(max_workers=2) as pool:
        a,b=list(pool.map(issue,range(2)))
    assert a==b and a["number"].startswith(str(today.year)+"-") and "TEST" not in a["number"]
    original=req(booked+"/pdf")
    assert req(path)["official_issued"] and not req(path)["test_issuance"]
    req(path,409,"PUT",{**args,"version":1},csrf=True)
    assert req(booked)["originalPdf"] is True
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
        wrong_review=req(wrong+"/official-preview?version=1")
        req(wrong_book+"/issue",409,"POST",{"version":1,"reviewFingerprint":wrong_review["reviewFingerprint"],"acknowledged":True,"language":"en"},csrf=True)
        assert not req(wrong).get("official_issued")
        cur=req(vat)
        req(vat,200,"PUT",{"expectedRevision":cur["revision"],"status":"UNCONFIRMED"},csrf=True)
        assert req(vat+"/from-directory",200,"POST",csrf=True)["profile"]["fursStatus"]=="IDENTIFIED"
        p,book,_=create(True)
        rev=req(p+"/official-preview?version=1")
        issued=req(book+"/issue",200,"POST",{"version":1,"reviewFingerprint":rev["reviewFingerprint"],"acknowledged":True,"language":"en"},csrf=True)
        assert int(issued["number"].split("-")[1])==int(a["number"].split("-")[1])+1
        data=req(book)
        assert data["netTotal"]=="100.00" and data["vatAmount"]=="22.00" and data["total"]=="122.00",data
        content=req(book+"/pdf")
        if shutil.which("pdftotext"):
            txt=subprocess.check_output(["pdftotext","-","-"],input=content).decode()
            assert all(x in txt for x in ("100.00","22.00","122.00","SI12345678")) and "Article 94" not in txt
    print("Live invoice path verified on disposable data: real sequential numbering, immutable original, locks, date range and scope.")
