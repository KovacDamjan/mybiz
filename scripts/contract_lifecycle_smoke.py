"""Contract and generated-draft lifecycle checks against a disposable database."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
import uuid
from zoneinfo import ZoneInfo


def verify_contract_lifecycle(req, api, other_org):
    new_id = lambda: str(uuid.uuid4())
    day = datetime.now(ZoneInfo("Europe/Ljubljana")).date().isoformat()
    partner = new_id()
    req(api+"/partners/"+partner, 200, "PUT", {
        "name":"Synthetic contract lifecycle customer","kind":"CUSTOMER","country":"SI",
        "active":True,"paymentDays":10,"discount":"0"}, csrf=True)
    contracts = api+"/recurring-contracts"
    drafts = api+"/invoice-drafts"
    template = {"version":0,"partnerId":partner,"title":"Synthetic contract lifecycle",
        "invoiceDate":day,"dueDate":day,"intervalMonths":1,"active":True,"notes":"",
        "documentDiscount":"0","lines":[{"description":"Contract test line","unit":"h",
            "quantity":"1","price":"25","discount":"0"}]}

    def create():
        path=contracts+"/"+new_id()
        req(path,200,"PUT",template,csrf=True)
        return path

    unused=create()
    req(unused+"?version=1",403,"DELETE")
    req(unused+"?version=0",400,"DELETE",csrf=True)
    req(unused+"?version=2",409,"DELETE",csrf=True)
    req(unused.replace(api,"/api/v1/organizations/"+other_org)+"?version=1",403,"DELETE",csrf=True)
    req(unused+"?version=1",204,"DELETE",csrf=True)
    req(unused,404)

    used=create()
    generated=req(used+"/generate",200,"POST",{"version":1},csrf=True)["created"][0]
    draft=drafts+"/"+generated["draftId"]
    req(used+"?version=1",409,"DELETE",csrf=True)
    req(draft+"?version=2",409,"DELETE",csrf=True)
    req(draft+"?version=1",403,"DELETE")
    req(draft+"?version=1",204,"DELETE",csrf=True)
    req(draft,404)
    assert req(used+"/runs")==[{**generated,"draftId":None}]
    assert req(used+"/generate",200,"POST",{"version":1},csrf=True)["created"]==[]
    assert req(used+"/runs")[0]["draftId"] is None
    req(used+"?version=1",409,"DELETE",csrf=True)
    req(used+"/pause",403,"POST",{"version":1})
    req(used+"/pause",409,"POST",{"version":2},csrf=True)
    paused=req(used+"/pause",200,"POST",{"version":1},csrf=True)
    assert paused["active"] is False and paused["version"]==2
    assert req(used+"/generate",200,"POST",{"version":2},csrf=True)["outcome"]=="PAUSED"
    assert req(used+"/runs")[0]["draftId"] is None

    # These requests share the same contract row lock. They must not both mutate state.
    raced=create()
    def generate():
        return req(raced+"/generate",(200,404),"POST",{"version":1},csrf=True)
    def remove():
        req(raced+"?version=1",(204,409),"DELETE",csrf=True)
    with ThreadPoolExecutor(max_workers=2) as pool:
        g, d = pool.submit(generate), pool.submit(remove)
        output=g.result()
        d.result()
    if output is None:
        req(raced,404)
    else:
        runs=req(raced+"/runs")
        assert runs==output["created"] and len(runs)==1
        assert req(drafts+"/"+runs[0]["draftId"])["total"]=="25.00"
    print("Contract lifecycle verified: version/owner/CSRF checks, delete vs generate race, pause, draft deletion, retained cancelled period.")


def verify_contract_browser(req, api, base, username, password):
    import json
    import os
    import shutil
    import socket
    import subprocess
    import urllib.error
    import urllib.request
    from invoice_browser_smoke import ELEMENT, eventually

    day = datetime.now(ZoneInfo("Europe/Ljubljana")).date().isoformat()
    partner, unused, used = (str(uuid.uuid4()) for _ in range(3))
    req(api+"/partners/"+partner,200,"PUT",{"name":"Synthetic contract browser",
        "country":"SI","kind":"CUSTOMER","paymentDays":10,"discount":"0","active":True},csrf=True)
    contracts=api+"/recurring-contracts/"
    template={"version":0,"partnerId":partner,"title":"Browser contract",
        "invoiceDate":day,"dueDate":day,"intervalMonths":1,"active":True,"documentDiscount":"0",
        "lines":[{"description":"Contract browser line","unit":"h","quantity":"1","price":"25","discount":"0"}]}
    for c in (unused,used):
        req(contracts+c,200,"PUT",template,csrf=True)
    generated=req(contracts+used+"/generate",200,"POST",{"version":1},csrf=True)["created"][0]["draftId"]
    driver=shutil.which("chromedriver") or os.path.join(os.environ["CHROMEWEBDRIVER"],"chromedriver")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        port=sock.getsockname()[1]
    origin=f"http://127.0.0.1:{port}"

    def call(method,path,body=None):
        request=urllib.request.Request(origin+path,method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Content-Type":"application/json"})
        with urllib.request.urlopen(request,timeout=40) as response:
            return json.load(response)["value"]

    def ready():
        try:
            return call("GET","/status").get("ready")
        except urllib.error.URLError:
            return False

    with subprocess.Popen([driver,f"--port={port}"],stdout=subprocess.DEVNULL) as process:
        root=None
        try:
            eventually(ready)
            session=call("POST","/session",{"capabilities":{"alwaysMatch":{
                "browserName":"chrome","goog:chromeOptions":{
                    "args":["--headless","--no-sandbox","--disable-dev-shm-usage","--disable-background-networking"],
                    **({"binary":os.environ["MYBIZ_CHROME_BINARY"]} if os.environ.get("MYBIZ_CHROME_BINARY") else {})}}}})
            root="/session/"+session["sessionId"]
            def js(code,*args):
                return call("POST",root+"/execute/sync",{"script":code,"args":list(args)})
            def find(css):
                def available():
                    try:
                        return call("POST",root+"/element",{"using":"css selector","value":css})[ELEMENT]
                    except urllib.error.HTTPError as error:
                        if error.code==404:
                            return False
                        raise
                return root+"/element/"+eventually(available)
            def click(css):
                call("POST",find(css)+"/click",{})
            def fill(css,value):
                call("POST",find(css)+"/value",{"text":value})
            def row(ident):
                return f"#contracts li:has([data-document-id='{ident}'])"
            def available(css):
                return js("return Boolean(document.querySelector(arguments[0])?.getClientRects().length)",css)
            call("POST",root+"/window/rect",{"width":390,"height":844})
            call("POST",root+"/url",{"url":base})
            fill("#username",username)
            fill("#password",password)
            click(".login-form button")
            click("nav a[href='#contracts']")
            remove=row(unused)+" [data-delete-contract]"
            stop=row(used)+" [data-stop-contract]"
            eventually(lambda: available(remove) and available(stop))
            assert not available(row(used)+" [data-delete-contract]")
            click("#theme option[value=dark]")
            eventually(lambda: js("return getComputedStyle(document.documentElement).colorScheme==='dark';"))
            click(remove)
            eventually(lambda: available("#mybiz-confirmation[open] [data-confirm-cancel]"))
            assert js("""const modal=document.querySelector('#mybiz-confirmation');
                return getComputedStyle(modal).backgroundColor===getComputedStyle(document.querySelector('.workspace-top')).backgroundColor
                    && modal.getBoundingClientRect().width <= document.documentElement.clientWidth;""")
            js("location.hash='#overview';")
            eventually(lambda: not available("#mybiz-confirmation[open]"))
            assert req(contracts+unused)["version"]==1, "Leaving the dialog must not delete"
            click("nav a[href='#contracts']")
            eventually(lambda: available(remove))
            click(remove)
            eventually(lambda: available("#mybiz-confirmation[open] [data-confirm-accept]"))
            assert js("return document.activeElement?.hasAttribute('data-confirm-cancel');")
            click("#mybiz-confirmation [data-confirm-accept]")
            eventually(lambda: not available(row(unused)+" [data-document-id]") and req(contracts+unused,404) is None)
            click(stop)
            eventually(lambda: not available(stop))
            assert req(contracts+used)["active"] is False
            click(f"#contracts [data-document-id='{used}']")
            click(f"#contracts a[href='#invoice-drafts/{generated}']")
            click("#invoice-back-to-list")
            delete=f"#invoice-drafts li:has([data-document-id='{generated}']) [data-delete-draft]"
            eventually(lambda: available(delete))
            click(delete)
            eventually(lambda: available("#mybiz-confirmation[open] [data-confirm-accept]"))
            assert js("return document.activeElement?.hasAttribute('data-confirm-cancel');")
            click("#mybiz-confirmation [data-confirm-accept]")
            eventually(lambda: not available(delete))
            assert req(contracts+used+"/runs")[0]["draftId"] is None
            click("nav a[href='#contracts']")
            # The editor may still be open. Opening it explicitly refreshes stored history.
            reopened=f"#contracts [data-document-id='{used}']"
            eventually(lambda: available(reopened))
            click(reopened)
            eventually(lambda: js("return document.querySelector('#contracts .contract-runs')?.innerText.includes('preskočeno') || document.querySelector('#contracts .contract-runs')?.innerText.includes('skipped');"))
            assert not available(f"#contracts a[href='#invoice-drafts/{generated}']")
            print("Contract browser verified: delete unused, stop used, and delete generated unissued draft with skipped period.")
        finally:
            if root:
                call("DELETE",root)
            process.terminate()
