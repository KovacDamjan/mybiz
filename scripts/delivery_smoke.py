"""Manual delivery evidence checks using synthetic invoice records only."""
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from uuid import uuid4

def verify_delivery(req, api, other_org, invoice, issue_day):
    root=api+"/invoice-delivery/TEST/"+invoice
    issued=date.fromisoformat(issue_day)
    assert req(root)["current"] is None and req(root)["history"]==[]
    req(api+"/invoice-delivery/BOOKED/"+invoice,404)
    req(f"/api/v1/organizations/{other_org}/invoice-delivery/TEST/{invoice}",403)
    req(root+"?before=0",400)

    def event(revision,kind="SENT",**fields):
        return {"expectedRevision":revision,"attested":True,"kind":kind,"channel":"EMAIL","happenedOn":issued.isoformat(),
                "evidence":"Synthetic manual event","correctedRequestId":None,**fields}
    def send(payload,status=200,key=None,csrf=True):
        return req(root+"/events/"+(key or str(uuid4())),status,"PUT",payload,csrf=csrf)

    send(event(0),403,csrf=False)
    for payload in (event(0,attested=False),event(0,attested=None),event(0,evidence=" "),event(0,evidence="a\x00b"),event(0,happenedOn=(issued-timedelta(days=1)).isoformat()),
                    event(0,happenedOn=(issued+timedelta(days=2)).isoformat()),event(0,channel=None),event(0,correctedRequestId=str(uuid4()))):
        send(payload,400)
    send(event(0,"ACKNOWLEDGED"),409)
    key=str(uuid4())
    with ThreadPoolExecutor(max_workers=4) as worker:
        results=list(worker.map(lambda _:send(event(0),key=key),range(5)))
    assert all(r==results[0] for r in results) and results[0]["revision"]==1
    send(event(0,evidence="Changed retry"),409,key=key)
    ack=send(event(1,"ACKNOWLEDGED"))
    assert req(root)["current"]["requestId"]==ack["requestId"]
    send(event(2,"FAILED"),409)
    correction=event(2,"CORRECTION",channel=None,happenedOn=None,evidence="Synthetic incorrect acknowledgment",
                     correctedRequestId=ack["requestId"])
    send({**correction,"correctedRequestId":key},409)
    send(correction)
    row=req(root)
    assert row["revision"]==3 and row["current"]["kind"]=="SENT"
    assert row["history"][1]["kind"]=="ACKNOWLEDGED" and row["history"][1]["corrected"]
    assert send(event(1,"ACKNOWLEDGED"),key=ack["requestId"])==ack
    send(event(3,"FAILED"))
    send(event(4,"ACKNOWLEDGED"),409)
    with ThreadPoolExecutor(max_workers=2) as worker:
        distinct=list(worker.map(lambda i:send(event(4,"SENT",evidence="Attempt "+str(i)),(200,409)),range(2)))
    assert sum(r is not None for r in distinct)==1
    for revision in range(5,16):
        send(event(revision))
    page=req(root)
    assert page["revision"]==16 and len(page["history"])==15 and page["nextBefore"]==2
    older=req(root+"?before=2")
    assert len(older["history"])==1 and older["history"][0]["revision"]==1 and older["revision"]==16
    print("Manual delivery passed: tenant and scope, valid transitions, idempotency, concurrent stale guards, audit correction and paging")
