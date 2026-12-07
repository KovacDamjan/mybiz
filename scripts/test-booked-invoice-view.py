"""Browser acceptance of immutable invoice details; only after the disposable fixture."""
from datetime import date, timedelta
import json
import os
import shutil
import socket
import subprocess
import urllib.error
import urllib.request
from invoice_browser_smoke import eventually

buyer = "b0000000-0000-4000-8000-000000000001"
draft = "b0000000-0000-4000-8000-000000000002"
absent = "b0000000-0000-4000-8000-000000000003"
base = os.environ.get("MYBIZ_TEST_URL", "http://127.0.0.1:8088")
driver = shutil.which("chromedriver") or os.path.join(os.environ["CHROMEWEBDRIVER"], "chromedriver")
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    origin = f"http://127.0.0.1:{sock.getsockname()[1]}"
port = origin.rsplit(":", 1)[1]

def call(method, path, body=None):
    req = urllib.request.Request(origin + path, method=method,
        data=None if body is None else json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60 if path == "/session" else 15) as result:
            return json.load(result)["value"]
    except urllib.error.HTTPError as error:
        raise AssertionError(json.load(error)) from error

def ready():
    try:
        return call("GET", "/status")["ready"]
    except urllib.error.URLError:
        return False

def anonymous_denial():
    try:
        urllib.request.urlopen(base+"/api/v1/organizations/"+absent+"/booked-invoices/"+draft, timeout=5)
        raise AssertionError("Anonymous API read was allowed")
    except urllib.error.HTTPError as error:
        assert error.code == 401, error.code

anonymous_denial()
try:
    urllib.request.urlopen(base+"/api/v1/organizations/"+absent+"/finance/receivables/summary",timeout=5)
    raise AssertionError("Anonymous balance summary was allowed")
except urllib.error.HTTPError as error:
    assert error.code == 401, error.code
with subprocess.Popen([driver,f"--port={port}"],stdout=subprocess.DEVNULL) as process:
    root = None
    try:
        eventually(ready)
        session = call("POST","/session",{"capabilities":{"alwaysMatch":{"browserName":"chrome","goog:chromeOptions":{
            "args":["--headless","--no-sandbox","--disable-dev-shm-usage","--disable-background-networking"],
            **({"binary":os.environ["MYBIZ_CHROME_BINARY"]} if os.environ.get("MYBIZ_CHROME_BINARY") else {})}}}})["sessionId"]
        root = "/session/"+session
        def js(script,*args,async_=False):
            return call("POST",root+"/execute/"+("async" if async_ else "sync"),{"script":script,"args":list(args)})
        def click(selector):
            def hit():
                return js("const e=document.querySelector(arguments[0]); if(!e?.offsetWidth) return false; e.click(); return true;",selector)
            try:
                eventually(hit)
            except AssertionError as error:
                raise AssertionError(f"Element not visible: {selector}") from error
        def open_workspace(route):
            if route in ("invoice-drafts", "catalog", "tax-review"):
                click(f"nav.primary-nav a[href='#{route}']")
                return
            def open_details(selector):
                if not js("return document.querySelector(arguments[0])?.open;",selector):
                    click(selector+" > summary")
                eventually(lambda: js("return document.querySelector(arguments[0])?.open;",selector))
            open_details(".workspace-settings")
            if route not in ("company-profile", "partners", "document-branding", "account-security"):
                open_details(".workspace-settings-links > details")
            click(f".workspace-settings-links a[href='#{route}']")
        def select_locale(locale):
            js("""const e=document.querySelector('#locale'); e.value=arguments[0];
                e.dispatchEvent(new Event('change',{bubbles:true}));""",locale)
            eventually(lambda: js("return document.documentElement.lang===arguments[0];",locale))

        call("POST",root+"/window/rect",{"width":1280,"height":900})
        call("POST",root+"/url",{"url":base})
        eventually(lambda: js("return !!document.querySelector('.login-form button');"))
        for selector,key in (("#username","MYBIZ_OWNER_USERNAME"),("#password","MYBIZ_OWNER_PASSWORD")):
            element=call("POST",root+"/element",{"using":"css selector","value":selector})
            call("POST",root+"/element/"+next(iter(element.values()))+"/value",{"text":os.environ[key]})
        click(".login-form button")
        open_workspace("partners")
        select_locale("sl")
        click(f"[data-partner-id='{buyer}'] [data-partner-action=activity]")
        click(f"[data-partner-record='{draft}'] a[href='#booked-invoice/{draft}']")
        eventually(lambda: js("return document.querySelector('.booked-invoice')?.innerText.includes('Sample frozen buyer');"))
        def assert_view(title, total):
            details=js("""const card=document.querySelector('.booked-invoice');
                return {title:card.querySelector('h1').textContent,text:card.innerText,
                commands:card.querySelectorAll('button, form, [download]').length,
                links:[...card.querySelectorAll('a')].map(a=>a.getAttribute('href')),
                fits:card.scrollWidth <= card.clientWidth+1 && document.documentElement.scrollWidth <= innerWidth+1,
                injected:!!card.querySelector('.booked-lines b'),focus:document.activeElement?.id};""")
            assert details["title"].startswith(title) and details["fits"] and not details["injected"], details
            assert details["commands"]==0 and set(details["links"])=={"#partners","#invoice-drafts"},details
            assert all(x in details["text"] for x in ("Sample frozen buyer","Sample frozen seller","<b>literal</b>",total)),details
            assert "Sample edited buyer" not in details["text"] and "SI56191000000123438" not in details["text"],details
            return details
        assert assert_view("Knjiženi račun ","1,55 EUR")["focus"]=="booked-invoice-title"
        call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.setDeviceMetricsOverride",
             "params":{"width":390,"height":844,"deviceScaleFactor":1,"mobile":True}})
        select_locale("en")
        assert_view("Booked invoice ","1.55 EUR")

        result=js("""const [id,absent,done]=arguments;
            (async()=>{const me=await (await fetch('/api/v1/auth/me')).json();
             const url='/api/v1/organizations/'+me.organizations[0].id+'/booked-invoices/';
             const ok=await fetch(url+id), none=await fetch(url+absent), denied=await fetch('/api/v1/organizations/'+absent+'/booked-invoices/'+id);
             const data=await ok.json();
             return {statuses:[ok.status,none.status,denied.status],noStore:ok.headers.get('cache-control'),
               safe:!JSON.stringify(data).match(/iban|logoPng|vatAttestationId|payload/),total:data.total};
            })().then(done,e=>done({error:String(e)}));""",draft,absent,async_=True)
        assert result=={"statuses":[200,404,403],"noStore":"no-store","safe":True,"total":"1.55"},result

        js("location.hash='#booked-invoice/'+arguments[0];",absent)
        eventually(lambda: js("return document.querySelector('.booked-invoice [role=status]')?.textContent==='Invoice unavailable.';"))
        assert js("return !document.querySelector('.booked-invoice').innerText.includes('Sample frozen buyer');")
        click(".booked-invoice a[href='#partners']")
        eventually(lambda: js("return !!document.querySelector('#partner-activity')?.offsetWidth;"))
        open_workspace("credits")
        eventually(lambda: js("return [...(document.querySelector('#credits select')?.options||[])].some(o=>o.value===arguments[0]);",draft))
        js("""const select=document.querySelector('#credits select'); select.value=arguments[0];
            select.dispatchEvent(new Event('change',{bubbles:true}));""",draft)
        eventually(lambda: js("return document.querySelector('.credit-original')?.textContent.includes('Sample frozen buyer');"))
        source_link=f".credit-original a[href='#booked-invoice/{draft}']"
        assert js("const a=document.querySelector(arguments[0]); return a.target==='_blank' && a.rel.includes('noopener');",source_link)
        assert js("return document.querySelector('.credit-original a').textContent==='Open original invoice (new tab)';")
        select_locale("sl")
        assert js("return document.querySelector('.credit-original a').textContent==='Odpri izvirni račun (nov zavihek)';")
        select_locale("en")
        element=call("POST",root+"/element",{"using":"css selector","value":"#credit-editor textarea"})
        call("POST",root+"/element/"+next(iter(element.values()))+"/value",{"text":"Sample partial correction"})
        element=call("POST",root+"/element",{"using":"css selector","value":"#credit-editor input[type=number]"})
        call("POST",root+"/element/"+next(iter(element.values()))+"/value",{"text":"1.25"})
        eventually(lambda: js("return document.querySelector('#credits .summary-money')?.textContent==='€0.78';"))
        original_handle=call("GET",root+"/window")
        click(source_link)
        def new_tab():
            return next((x for x in call("GET",root+"/window/handles") if x!=original_handle),False)
        eventually(new_tab)
        call("POST",root+"/window",{"handle":new_tab()})
        eventually(lambda: js("return document.querySelector('.booked-invoice')?.innerText.includes('Sample frozen buyer');"))
        assert_view("Booked invoice ","1.55 EUR")
        call("DELETE",root+"/window")
        call("POST",root+"/window",{"handle":original_handle})
        assert js("""return document.querySelector('#credit-editor textarea').value==='Sample partial correction'
            && document.querySelector('#credit-editor input[type=number]').value==='1.25'
            && document.querySelector('#credits .summary-money').textContent==='€0.78';""")
        click("#credits button[form=credit-editor]")
        eventually(lambda: js("return document.querySelector('#credits .feedback.success')?.textContent==='Credit note draft saved.';"))
        assert js("return !!document.querySelector(arguments[0]);",source_link)
        balances = js("""const [buyer,draft,other,done]=arguments;
            (async()=>{
              const me=await (await fetch('/api/v1/auth/me')).json();
              const auth='/api/v1/auth/';
              const finance='/api/v1/organizations/'+me.organizations[0].id+'/finance/';
              const summary=async()=>{
                const response=await fetch(finance+'receivables/summary');
                if(!response.ok||response.headers.get('cache-control')!=='no-store')throw Error('summary headers');
                const data=await response.json();
                if(data.currency!=='EUR'||!/^\\d{4}-\\d{2}-\\d{2}$/.test(data.asOf))throw Error('summary metadata');
                return data;
              };
              const put=async(path,value)=>{
                const token=await (await fetch(auth+'csrf')).json();
                const response=await fetch(finance+path,{method:'PUT',headers:{
                  'Content-Type':'application/json',[token.headerName]:token.token
                },body:JSON.stringify(value)});
                if(!response.ok)throw Error('fixture request failed: '+response.status);
              };
              const before=await summary(), date=before.asOf;
              const receipt='receipts/'+crypto.randomUUID();
              await put(receipt,{mode:'OFFICIAL',partnerId:buyer,paidOn:date,currency:'EUR',
                amount:'0.60',note:'Synthetic partial receipt',allocations:[{invoiceId:draft,amount:'0.60'}]});
              const partial=await summary();
              await put(receipt+'/void',{reason:'Synthetic receipt reversal'});
              const restored=await summary();
              const forbidden=await fetch('/api/v1/organizations/'+other+'/finance/receivables/summary');
              return {values:[before,partial,restored].map(x=>[x.outstanding,x.overdue]),denied:forbidden.status};
            })().then(done,e=>done({error:String(e)}));""",buyer,draft,absent,async_=True)
        assert balances=={"values":[["1.55","0.00"],["0.95","0.00"],["1.55","0.00"]],"denied":403},balances
        open_workspace("overview")
        eventually(lambda: js('return document.querySelector(\'[data-receivable="outstanding"]\')?.textContent==="€1.55";'))
        assert js('return document.querySelector(\'[data-receivable="overdue"]\').textContent==="€0.00";')
        select_locale("sl")
        assert js('return document.querySelector(\'[data-receivable="outstanding"]\').textContent==="1,55 €";')
        assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
        open_workspace("partners")
        eventually(lambda: js("return location.hash==='#partners' && !document.querySelector('#receivable-snapshot');"))
        js("""window.mybizReceivablesFetch=window.fetch;
            window.fetch=(input,init)=>typeof input==='string' && input.endsWith('/finance/receivables/summary')
                ? Promise.resolve(new Response(null,{status:503})) : window.mybizReceivablesFetch(input,init);""")
        open_workspace("overview")
        eventually(lambda: js("return !!document.querySelector('#receivable-snapshot [role=alert]') && !!document.querySelector('#business-snapshot [data-snapshot-total]');"))
        assert js("return !document.querySelector('#receivable-snapshot [data-receivable]');")
        js("window.fetch=window.mybizReceivablesFetch;delete window.mybizReceivablesFetch;")
        click("#receivable-snapshot button")
        eventually(lambda: js("return document.querySelector('#receivable-snapshot [data-receivable=outstanding]')?.textContent==='1,55 €';"))
        click("#receivable-snapshot a[href='#finance']")
        eventually(lambda: js("return !!document.querySelector('#finance')?.offsetWidth;"))
        # The authenticated booked invoice is also a candidate for the annual review.
        # Mark dates outside the edited interval without deciding recognition or dropping the evidence.
        selected_date = js("""return new Intl.DateTimeFormat('sv-SE',{
            timeZone:'Europe/Ljubljana',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());""")
        issue_day = date.fromisoformat(selected_date)
        year = issue_day.year
        year_start, year_end = f"{year}-01-01", f"{year}-12-31"
        open_workspace("tax-review")
        select_locale("en")
        eventually(lambda: js("return !!document.querySelector('#tax-period-start')?.offsetWidth;"))
        def set_text(selector, value):
            js("""const e=document.querySelector(arguments[0]);
              Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(e,arguments[1]);
              e.dispatchEvent(new Event('input',{bubbles:true}));
              e.dispatchEvent(new Event('change',{bubbles:true}));""",selector,value)
        if js("return document.querySelector('#tax-year').value;")!=str(year):
            set_text("#tax-year",str(year))
            click("#tax-review .report-controls button[type=submit]")
            eventually(lambda: js("return document.querySelector('#tax-period-end')?.max.startsWith(arguments[0]);",str(year)))
        set_text("#tax-period-start",year_start)
        set_text("#tax-period-end",year_end)
        click("#revenue-evidence [aria-expanded=false]")
        eventually(lambda: js("""return [...document.querySelectorAll('#revenue-evidence .finance-history li')]
            .some(li=>li.textContent.includes('Sample frozen buyer'));"""))
        assert js("return !document.querySelector('#revenue-evidence [data-outside-period]');")
        # At the year boundary use the previous-day case rather than leaving the tax year.
        before = selected_date!=year_end
        selector, shorter, original = (
            ("#tax-period-start",str(issue_day+timedelta(days=1)),year_start) if before else
            ("#tax-period-end",str(issue_day-timedelta(days=1)),year_end))
        set_text(selector,shorter)
        english = "Before the period starts" if before else "After the period ends"
        slovenian = "Pred začetkom obdobja" if before else "Po koncu obdobja"
        eventually(lambda: js("return document.querySelector('#revenue-evidence .finance-history [data-outside-period]')?.textContent.includes(arguments[0]);",english))
        click("#revenue-evidence .finance-history li button")
        assert js("""return !!document.querySelector('li[data-evidence=ISSUED_INVOICE] [data-outside-period]')
            && document.querySelector('[data-evidence-total]').textContent==='€1.55';""")
        select_locale("sl")
        assert js("""const spans=[...document.querySelectorAll('li[data-evidence=ISSUED_INVOICE] [data-outside-period] span')];
            return spans.length===2 && spans.every(span=>span.textContent.includes(arguments[0]));""",slovenian)
        set_text(selector,original)
        assert js("""return !document.querySelector('#revenue-evidence [data-outside-period]')
            && document.querySelector('[data-evidence-total]').textContent==='1,55 €'
            && document.documentElement.scrollWidth<=document.documentElement.clientWidth;""")
        print("Annual revenue evidence: flags immutable invoice dates outside the draft period without dropping the evidence or changing totals, bilingual at 390px.")
        print("Receivable summary: booked invoice, exact partial allocation, reversal, and denial across organizations.")
        print("Booked invoice: authenticated frozen details, scoped JSON, literal text, SL desktop and EN 390px partner navigation.")
    finally:
        if root:
            call("DELETE",root)
        process.terminate()
