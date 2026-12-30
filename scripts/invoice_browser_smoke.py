"""Drive Chromium through ChromeDriver. Uses only synthetic Compose test data."""
import base64
import json
import os
import shutil
import socket
import subprocess
import tempfile
from pathlib import Path
import time
import urllib.error
import urllib.request


ELEMENT = "element-6066-11e4-a52e-4f735466cecf"


def eventually(check):
    for _ in range(100):
        result = check()
        if result:
            return result
        time.sleep(0.1)
    raise AssertionError("Browser did not reach expected state: " + check.__name__)


def verify_final_review(base, username, password, buyer, draft_id, rehearsal, credit_source, finance_source, linked, archived_copy_source):
    driver = shutil.which("chromedriver") or os.path.join(os.environ["CHROMEWEBDRIVER"], "chromedriver")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    origin = f"http://127.0.0.1:{port}"

    def call(method, path, body=None, retry=False):
        request = urllib.request.Request(origin + path, method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=60 if path == '/session' else 15) as result:
                return json.load(result)["value"]
        except urllib.error.HTTPError as error:
            data = json.load(error).get("value", {})
            if retry and data.get("error") in ("no such element", "stale element reference"):
                return None
            raise AssertionError(f"WebDriver {method} {path}: {data.get('message', data)}") from error

    def driver_ready():
        try:
            return call("GET", "/status").get("ready")
        except urllib.error.URLError:
            return False

    with subprocess.Popen([driver, f"--port={port}"], stdout=subprocess.DEVNULL) as process:
        session = None
        try:
            eventually(driver_ready)
            session = call("POST", "/session", {"capabilities": {"alwaysMatch": {
                "browserName": "chrome",
                "goog:chromeOptions": {"args": ["--headless", "--no-sandbox", "--disable-dev-shm-usage", "--no-first-run", "--disable-background-networking"],
                    **({"binary":os.environ["MYBIZ_CHROME_BINARY"]} if os.environ.get("MYBIZ_CHROME_BINARY") else {})},
            }}})["sessionId"]
            root = "/session/" + session

            def js(script, *args):
                return call("POST", root + "/execute/sync", {"script": script, "args": list(args)})

            def find(selector, by="css selector"):
                def located():
                    e = call("POST", root + "/element", {"using": by, "value": selector}, retry=True)
                    return (root + "/element/" + e[ELEMENT]) if e else None
                return eventually(located)

            def click(selector, by="css selector"):
                call("POST", find(selector, by) + "/click", {})

            def answer_confirmation(accept, escape=False):
                info=eventually(lambda: js("""
                    const d=document.querySelector('#mybiz-confirmation[open]');
                    if(!d)return null;
                    const rect=d.getBoundingClientRect();
                    return {title:d.querySelector('h2').textContent, message:d.querySelector('p').textContent,
                        safeFocus:document.activeElement?.hasAttribute('data-confirm-cancel'),
                        fits:rect.left>=0 && rect.right<=document.documentElement.clientWidth};
                """))
                assert info["title"] and info["message"] and info["safeFocus"] and info["fits"],info
                if escape:
                    type_text("#mybiz-confirmation [data-confirm-cancel]", "\ue00c")
                else:
                    click("#mybiz-confirmation "+("[data-confirm-accept]" if accept else "[data-confirm-cancel]"))
                eventually(lambda: js("return !document.querySelector('#mybiz-confirmation[open]');"))
                return info
            def open_details(selector):
                if not js("return document.querySelector(arguments[0])?.open;",selector):
                    click(selector+" > summary")
                eventually(lambda: js("return document.querySelector(arguments[0])?.open;",selector))

            def open_workspace(route):
                click(f".sidebar nav a[href='#{route}']")

            def invoice_list(test=False, discard=False):
                eventually(lambda: js("return ['#invoice-search','#invoice-back-to-list'].some(s=>document.querySelector(s)?.getClientRects().length);"))
                if js("return !!document.querySelector('#invoice-back-to-list')?.getClientRects().length;"):
                    click("#invoice-back-to-list")
                    if discard:
                        answer_confirmation(True)
                eventually(lambda: js("return !!document.querySelector('#invoice-search')?.getClientRects().length;"))
                if test:
                    open_details(".invoice-extra-views")
                stage="TEST" if test else "WORK"
                selector=f"#invoice-drafts [data-invoice-stage={stage}]"
                if not js("return document.querySelector(arguments[0])?.getAttribute('aria-pressed')==='true';",selector):
                    click(selector)
                eventually(lambda: js("return document.querySelector(arguments[0])?.getAttribute('aria-pressed')==='true';",selector))

            def type_text(selector, value):
                call("POST", find(selector) + "/value", {"text": value})

            def verify_dialog(title, notice, amount, delivery_limit=None):
                def dialog_contents():
                    return js("""
                        const d=document.querySelector('dialog[open]');
                        return d && ({
                            label:document.getElementById(d.getAttribute('aria-labelledby')).textContent,
                            text:d.innerText, focused:document.activeElement.id,
                            deliveryLimit:d.querySelector('#official-review-delivery-limit')?.textContent,
                            fits:d.getBoundingClientRect().width <= document.documentElement.clientWidth && d.scrollWidth <= d.clientWidth + 1,
                            buttons:[...d.querySelectorAll('button')].map(b=>b.textContent)
                        });
                    """)
                details = eventually(dialog_contents)
                assert details["label"] == title, details
                assert notice in details["text"] and amount in details["text"], details
                if delivery_limit is not None:
                    assert details["deliveryLimit"] == delivery_limit, details
                assert "SI56191000000123438" in details["text"] and buyer in details["text"], details
                assert details["focused"] == "official-review-title" and details["fits"], details
                assert len(details["buttons"]) == (3 if rehearsal else 1), details

            call("POST", root + "/window/rect", {"width": 1280, "height": 900})
            call("POST", root + "/url", {"url": base})
            def system_colors(theme):
                call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.setEmulatedMedia","params":{
                    "features":[{"name":"prefers-color-scheme","value":theme}] if theme else [],
                }})
            def verify_theme(theme,preference):
                eventually(lambda: js("""const [theme,preference]=arguments;
                    return getComputedStyle(document.documentElement).colorScheme===theme &&
                        document.querySelector('#theme')?.value===preference &&
                        getComputedStyle(document.documentElement).getPropertyValue('--canvas').trim()===(theme==='dark'?'#111926':'#f6f5f2');
                """,theme,preference))
            system_colors("dark")
            verify_theme("dark","system")
            click("#theme option[value=light]")
            verify_theme("light","light")
            type_text("#username", username)
            type_text("#password", password)
            click(".login-form button")
            eventually(lambda: js("return !!document.querySelector('nav');"))
            call("POST", root + "/refresh", {})
            eventually(lambda: js("return !!document.querySelector('nav');"))
            verify_theme("light","light")
            click("#theme option[value=system]")
            verify_theme("dark","system")
            system_colors("light")
            verify_theme("light","system")
            click("#theme option[value=dark]")
            verify_theme("dark","dark")
            click("#locale option[value=en]")
            eventually(lambda: js("return document.querySelector('#theme').getAttribute('aria-label')==='Color theme';"))
            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.setDeviceMetricsOverride","params":{
                "width":390,"height":844,"deviceScaleFactor":2,"mobile":True,
            }})
            open_workspace("document-branding")
            eventually(lambda: js("return document.querySelector('#document-branding h1')?.getClientRects().length;"))
            assert js("return document.documentElement.clientWidth===390 && document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("#theme option[value=system]")
            verify_theme("light","system")
            system_colors(None)
            click("#locale option[value=sl]")
            eventually(lambda: js("return document.querySelector('#theme').getAttribute('aria-label')==='Barvna tema';"))
            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.clearDeviceMetricsOverride","params":{}})
            print("Browser appearance passed: device preference, explicit overrides, reload, live device change and bilingual 390px toolbar")
            open_workspace("document-branding")
            eventually(lambda: js("return document.querySelector('#document-logo-file')?.disabled===false;"))
            from branding_smoke import png
            with tempfile.TemporaryDirectory() as images:
                logo=Path(images)/"synthetic-logo.png"
                logo.write_bytes(png())
                type_text("#document-logo-file",str(logo))
                click("#document-branding button[type=submit]")
                eventually(lambda: js("return document.querySelector('#document-branding img')?.naturalWidth===48;"))
                call("POST", root + "/goog/cdp/execute", {"cmd":"Emulation.setDeviceMetricsOverride", "params":{
                    "width":390, "height":844, "deviceScaleFactor":2, "mobile":True,
                }})
                eventually(lambda: js("""const card=document.querySelector('.document-branding-card');
                    return card.scrollWidth<=card.clientWidth+1;"""))
                js("const l=document.getElementById('locale');l.value='en';l.dispatchEvent(new Event('change',{bubbles:true}));")
                eventually(lambda: js("return document.querySelector('#document-branding h1').textContent==='Document appearance';"))
                click("#document-branding button.secondary-button")
                eventually(lambda: js("return document.querySelector('.document-branding-preview').textContent==='No logo is set.';"))
                js("const l=document.getElementById('locale');l.value='sl';l.dispatchEvent(new Event('change',{bubbles:true}));")
                eventually(lambda: js("return document.querySelector('#document-branding h1').textContent==='Videz dokumentov';"))
                call("POST", root + "/goog/cdp/execute", {"cmd":"Emulation.clearDeviceMetricsOverride", "params":{}})
            print("Browser branding passed: file upload, preview, removal and bilingual 390px layout")
            open_workspace("company-profile")
            eventually(lambda: js("""const input=document.querySelector('#company-legalName');
                return !!input && input.getClientRects().length>0 && input.value.length>0;"""))
            original_name=js("return document.querySelector('#company-legalName').value;")
            original_iban=js("return document.querySelector('#company-iban').value;")
            assert original_iban=="SI56191000000123438"
            def replace_text(selector,value):
                call("POST",find(selector)+"/clear",{})
                type_text(selector,value)
            replace_text("#company-iban","SI00123")
            eventually(lambda: js("return document.querySelector('#company-iban').getAttribute('aria-invalid')==='true';"))
            assert js("return document.querySelector('#company-profile button[type=submit]').disabled;")
            replace_text("#company-iban","si56 1910 0000 0123 438")
            replace_text("#company-legalName","Synthetic Company profile UI")
            click("#company-profile button[type=submit]")
            eventually(lambda: js("return document.querySelector('#company-profile [role=status]')?.textContent.includes('so shranjeni');"))
            assert js("return document.querySelector('.workspace-id strong').textContent==='Synthetic Company profile UI';")
            assert js("return document.querySelector('#company-iban').value==='SI56191000000123438';")
            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.setDeviceMetricsOverride","params":{
                "width":390,"height":844,"deviceScaleFactor":2,"mobile":True,
            }})
            click("#locale option[value=en]")
            eventually(lambda: js("return document.querySelector('#company-profile-title').textContent==='Company details';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            replace_text("#company-legalName",original_name)
            click("#company-profile button[type=submit]")
            eventually(lambda: js("return document.querySelector('#company-profile [role=status]')?.textContent.includes('Company details saved');"))
            click("#locale option[value=sl]")
            eventually(lambda: js("return document.querySelector('#company-profile-title').textContent==='Podatki podjetja';"))
            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.clearDeviceMetricsOverride","params":{}})
            print("Browser company details passed: IBAN check, normalized save, refreshed name and bilingual 390px layout")
            assert js("return [...document.querySelectorAll('.sidebar nav a')].map(a=>a.getAttribute('href')).join('|')===arguments[0];","#overview|#quotes|#invoice-drafts|#credits|#contracts|#finance|#expenses|#assets|#reports|#tax-review|#tax-calendar|#partners|#catalog|#company-profile|#document-branding|#account-security|#administration")
            open_workspace("administration")
            eventually(lambda: js("return !!document.querySelector('#admin-title')?.getClientRects().length;"))
            assert js("return document.querySelectorAll('.admin-shortcuts a').length>=6 && !!document.querySelector('#admin-clean');")
            click("nav a[href='#invoice-drafts']")
            eventually(lambda: js("return document.querySelector('#invoice-drafts').closest('[hidden]')===null;"))
            click(f"#invoice-drafts button[data-document-id='{draft_id}']")
            open_details("#invoice-drafts .document-actions details")
            click("#invoice-final-review")
            verify_dialog("Končni predogled računa", "Račun ni izdan", "1,55 EUR",
                "Predogled ne preverja statusa kupca. Proračunskemu uporabniku moraš poslati e-račun, ki ga MyBiz še ne izdaja.")
            call("POST", find("dialog[open] h3") + "/value", {"text": "\ue00c"})
            def dismissed_and_focused():
                return js("return !document.querySelector('dialog[open]') && document.activeElement.matches('button[aria-haspopup=dialog]');")
            eventually(dismissed_and_focused)

            call("POST", root + "/goog/cdp/execute", {"cmd": "Emulation.setDeviceMetricsOverride", "params": {
                "width": 390, "height": 844, "deviceScaleFactor": 2, "mobile": True,
            }})
            click("#locale option[value=en]")
            eventually(lambda: js("return document.documentElement.clientWidth === 390 && document.documentElement.lang === 'en';"))
            click("#invoice-final-review")
            verify_dialog("Final invoice review", "This invoice has not been issued", "1.55 EUR",
                "This review does not verify the customer’s status. Budget users require a structured e-invoice, which MyBiz does not yet issue.")
            if rehearsal:
                assert js("return document.querySelector('.official-rehearsal button[type=submit]').disabled;")
                js("""const original=window.fetch;
                  window.fetch=async (...args)=>{
                    const result=await original(...args);
                    if(String(args[0]).includes('/official-preview/sample-pdf')){
                      const copy=result.clone(), prefix=(await copy.text()).slice(0,5);
                      window.sampleReviewResponse=[result.status,prefix,result.headers.get('content-disposition')];
                      window.fetch=original;
                    }
                    return result;
                  };""")
                click("//form[contains(@class,'official-rehearsal')]//button[normalize-space(.)='Download sample PDF']","xpath")
                eventually(lambda: js("return !!window.sampleReviewResponse;"))
                assert js("return window.sampleReviewResponse;")==[200,"%PDF-",'attachment; filename="invoice-preview-en.pdf"']
                eventually(lambda: js("return !document.querySelector('.official-rehearsal input').disabled;"))
                assert js("return document.querySelector('.official-rehearsal button[type=submit]').disabled;")
                click(".official-rehearsal input")
                assert not js("return document.querySelector('.official-rehearsal button').disabled;")
                # Update the seller outside the open dialog, with the same versioned API used by a second tab.
                def change_review_seller(update):
                    return call("POST", root + "/execute/async", {"script": r"""
                        const [update,done]=arguments;
                        (async()=>{
                          const me=await (await fetch('/api/v1/auth/me')).json();
                          const url='/api/v1/organizations/'+me.organizations[0].id;
                          const r=await fetch(url,{cache:'no-store'}), d=await r.json();
                          const t=await (await fetch('/api/v1/auth/csrf')).json();
                          if(update) window.reviewSellerName=d.legal_name;
                          const value=update?'Sample seller changed while reviewing':window.reviewSellerName;
                          return (await fetch(url,{method:'PUT',headers:{'Content-Type':'application/json',
                            'If-Match':r.headers.get('ETag'),[t.headerName]:t.token},
                            body:JSON.stringify({legalName:value,address:d.address,city:d.city,
                              postalCode:d.postal_code,taxNumber:d.tax_number,registrationNumber:d.registration_number,iban:d.iban})})).status;
                        })().then(done,e=>done(String(e)));
                    """, "args":[update]})
                assert change_review_seller(True)==200
                click(".official-rehearsal button[type=submit]")
                eventually(lambda: js("return document.querySelector('.official-rehearsal [role=alert]')?.textContent.includes('details have changed');"))
                eventually(lambda: js("return document.activeElement.matches('.official-rehearsal [role=alert]');"))
                assert js("""return document.querySelector('.official-rehearsal button[type=submit]').disabled
                    && !document.querySelector('.official-rehearsal input').checked;""")
                click("//form[contains(@class,'official-rehearsal')]//button[normalize-space(.)='Refresh review']","xpath")
                eventually(lambda: js("""return document.querySelector('dialog[open] .official-parties').textContent.includes(
                    'Sample seller changed while reviewing');"""))
                assert js("""return document.activeElement.id==='official-review-title'
                    && document.querySelector('.official-rehearsal button[type=submit]').disabled
                    && !document.querySelector('.official-rehearsal input').checked;""")
                click(".official-rehearsal input")
                click(".official-rehearsal button[type=submit]")
                eventually(lambda: js("return document.querySelector('.official-rehearsal [role=status]')?.textContent?.includes('No invoice was issued');"))
                assert change_review_seller(False)==200
                assert js("return document.querySelector('.official-rehearsal button').disabled;")
                print("Browser confirmed: stale seller rejected, refreshed review requires fresh acknowledgment, no issuance")
            click("dialog[open] > button")
            eventually(dismissed_and_focused)
            print("Browser review passed: Slovenian desktop, English 390px, accessible label, Escape and focus return")
            if rehearsal:
                invoice_list(test=True)
                click(f"#invoice-drafts [data-document-id='{credit_source}']")
                eventually(lambda: js("return document.querySelector('#invoice-delivery-current')?.textContent.includes('No entry recorded');"))
                assert js("return document.querySelector('#invoice-delivery-form button').disabled && document.querySelector('#invoice-delivery').textContent.includes('neither sends');")
                type_text("#delivery-evidence","Synthetic manual evidence")
                click("#delivery-confirm")
                click("#invoice-delivery-form button[type=submit]")
                eventually(lambda: js("return document.querySelector('#invoice-delivery-current strong')?.textContent==='Sending recorded';"))
                click("#delivery-kind option[value=ACKNOWLEDGED]")
                type_text("#delivery-evidence","Synthetic acknowledgment")
                click("#delivery-confirm")
                click("#invoice-delivery-form button[type=submit]")
                eventually(lambda: js("return document.querySelector('#invoice-delivery-current strong')?.textContent==='Receipt acknowledged in record';"))
                click("#delivery-correct")
                type_text("#delivery-evidence","Synthetic correction")
                click("#delivery-confirm")
                click("#invoice-delivery-form button[type=submit]")
                eventually(lambda: js("return document.querySelector('#invoice-delivery [data-delivery-kind=ACKNOWLEDGED]')?.textContent.includes('Corrected');"))
                click("#locale option[value='sl']")
                eventually(lambda: js("return document.querySelector('#invoice-delivery-current strong')?.textContent==='Pošiljanje evidentirano';"))
                assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
                click("#locale option[value='en']")
                print("Browser delivery record passed: manual check, sending, acknowledgment and correction on bilingual mobile layout")
            else:
                assert js("return !document.querySelector('#invoice-delivery');")

            def read_invoice(document_id):
                return call("POST",root+"/execute/async",{"script":"""
                    const [id, done]=arguments;
                    fetch('/api/v1/auth/me').then(r=>r.json()).then(m=>
                        fetch('/api/v1/organizations/'+m.organizations[0].id+'/invoice-drafts/'+id)
                    ).then(r=>r.json()).then(done).catch(()=>done(null));
                ""","args":[document_id]})

            original = credit_source if rehearsal else draft_id
            before = read_invoice(original)
            assert before["version"] == (1 if rehearsal else 2), before
            eventually(lambda: js("return document.querySelector('#invoice-copy-draft')?.textContent==='Copy to new draft';"))
            click("#invoice-copy-draft")
            eventually(lambda: js("return !!document.querySelector('#invoice-copy-status') && !document.querySelector('#invoice-drafts .issued-status');"))
            state = js("""
                const form=document.querySelector('#invoice-drafts-editor');
                const dates=[...form.querySelectorAll('input[type=date]')].map(e=>e.value);
                const now=new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date());
                const due=new Date(now+'T00:00:00Z');due.setUTCDate(due.getUTCDate()+10);
                return { dates, today:now, due:due.toISOString().slice(0,10), notes:form.querySelector('.document-notes textarea').value,
                    buyer:form.querySelector('select').value, manual:[...form.querySelectorAll('.line-source')].map(e=>e.textContent),
                    selected:!!document.querySelector('#invoice-drafts [data-document-id][aria-pressed=true]') };
            """)
            assert state["dates"] == [state["today"],state["due"],""], state
            assert state["notes"] == "" and state["buyer"] == before["partner_id"] and not state["selected"], state
            assert js("return !document.querySelector('#invoice-delivery');")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#invoice-copy-status').textContent.includes('še ni shranjena');"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#invoice-copy-status').textContent.includes('not saved');"))
            click("#invoice-drafts button[form=invoice-drafts-editor]")
            eventually(lambda: js("return !document.querySelector('#invoice-copy-status') && !!document.querySelector('#invoice-drafts [data-document-id][aria-pressed=true]');"))
            new_id=js("return document.querySelector('#invoice-drafts [data-document-id][aria-pressed=true]').dataset.documentId;")
            assert new_id != original and read_invoice(original) == before
            cloned=read_invoice(new_id)
            keys=["description","unit","quantity","price","discount","amount"]
            assert [[line[k] for k in keys] for line in cloned["lines"]] == [[line[k] for k in keys] for line in before["lines"]]
            assert all(line["product_id"] is None for line in cloned["lines"])
            assert cloned["document_discount"]==before["document_discount"] and cloned["total"]==before["total"]
            assert not cloned["test_issuance"] and not cloned["service_date"] and not cloned["notes"]
            invoice_list()
            click(f"#invoice-drafts [data-document-id='{archived_copy_source}']")
            saved_button=json.dumps(f"[data-document-id='{archived_copy_source}']")
            eventually(lambda: js(f"return document.querySelector({saved_button})?.getAttribute('aria-pressed')==='true';"))
            click("#invoice-copy-draft")
            eventually(lambda: js("return document.querySelector('#invoice-copy-status')?.textContent.includes('no longer available');"))
            assert js("return document.querySelector('#invoice-drafts-editor select').value==='' && !document.querySelector('#invoice-drafts-editor select').checkValidity();")
            click(f"//form[@id='invoice-drafts-editor']//select/option[normalize-space(.)='{buyer}']","xpath")
            click("#invoice-drafts button[form=invoice-drafts-editor]")
            eventually(lambda: js("return !document.querySelector('#invoice-copy-status');"))
            print("Browser invoice copy passed: unchanged originals, archived customer replacement, clean dates and status, bilingual mobile")

            open_workspace("quotes")
            eventually(lambda: js("return document.querySelector('#invoice-drafts').closest('[hidden]') !== null;"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("//section[@id='quotes']//header/button[normalize-space(.)='New quote']", "xpath")
            click(f"//section[@id='quotes']//form//select[@required]/option[normalize-space(.)='{buyer}']", "xpath")
            type_text("#quotes fieldset fieldset textarea", "Browser quote consultation")
            type_text("#quotes fieldset fieldset input:not([type=number])", "h")
            field = find("//section[@id='quotes']//label[contains(.,'Unit price')]/input", "xpath")
            call("POST", field + "/value", {"text": "\ue009a\ue00025"})
            click("//section[@id='quotes']//form//select[not(@required)]/option[contains(.,'Test product')]", "xpath")
            click("#quotes button[type=submit]")
            eventually(lambda: js("return [...document.querySelectorAll('#quotes [role=status]')].some(e=>e.textContent==='Quote saved.');"))
            inline = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1];
                const links=[...document.querySelectorAll('#quotes .quote-pdf-actions a')];
                Promise.all(links.map(a=>fetch(a.href).then(r=>[r.status,r.headers.get('content-type'),r.headers.get('content-disposition')])))
                    .then(done).catch(e=>done([String(e)]));
            """, "args":[]})
            assert len(inline)==2 and all(r[0]==200 and r[1].startswith("application/pdf") for r in inline), inline
            assert inline[0][2].startswith("inline;") and inline[1][2].startswith("attachment;"), inline
            print("Browser quote PDF passed: preview and download return the saved English PDF")
            click("//section[@id='quotes']//button[normalize-space(.)='Create invoice draft']", "xpath")
            click("#quotes a[href^='#invoice-drafts/']")
            eventually(lambda: js("return document.querySelector('#invoice-drafts fieldset fieldset textarea')?.value==='Browser quote consultation';"))
            assert js("return document.querySelectorAll('#invoice-drafts fieldset fieldset').length===2;")
            assert js("return !!document.querySelector('#invoice-drafts button[type=submit][form=invoice-drafts-editor]');")
            assert js("return !document.querySelector('#quotes form');")
            eventually(lambda: js("return document.querySelector('nav [aria-current=page]').getAttribute('href') === '#invoice-drafts';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser quote passed: manual and catalog lines, save, convert and open editable invoice draft on mobile")

            open_workspace("credits")
            eventually(lambda: js("return document.querySelector('#credits').closest('[hidden]')===null;"))
            if credit_source:
                click("//section[@id='credits']//button[normalize-space(.)='Test invoices']", "xpath")
                credit_option = f"#credits .credit-source-picker option[value='{credit_source}']"
                click(credit_option)
                type_text("#credit-editor textarea", "Sample credit for service not provided")
                click("//section[@id='credits']//button[normalize-space(.)='Use all quantities']", "xpath")
                assert js("return document.querySelector('#credits .summary-money').textContent==='€1.55';")
                click("#credits button[form=credit-editor]")
                eventually(lambda: js("return [...document.querySelectorAll('#credits [role=status]')].some(e=>e.textContent==='Credit note draft saved.');"))
                assert js("return document.querySelector('#credits .credit-test-note').textContent.includes('Not a valid document');")
                click("#credit-batch > button")
                eventually(lambda: js("""return [...document.querySelectorAll('.credit-batch-options label')]
                    .some(l=>l.textContent.includes('Batch sample half 2'));"""))
                click("//div[@id='credit-batch']//label[contains(.,'Batch sample half 1')]/input","xpath")
                click("#credit-batch-calculate")
                eventually(lambda: js("return document.querySelector('#credit-batch [role=alert]')?.textContent.includes('exceed');"))
                eventually(lambda: js("return document.querySelector('[data-credit-batch-blocked-line]')?.textContent.includes('Line 1');"))
                assert js("return document.querySelector('#credit-batch .credit-test-note').textContent.includes('not credits already issued');")
                click(".credit-batch-selected li:first-child button")
                click("//div[@id='credit-batch']//label[contains(.,'Batch sample half 2')]/input","xpath")
                click("#credit-batch-calculate")
                eventually(lambda: js("return document.querySelector('[data-credit-batch-total]')?.textContent==='€1.55';"))
                assert js("return document.querySelector('.credit-batch-result').textContent.includes('€0.77');")
                click("#locale option[value='sl']")
                eventually(lambda: js("return document.querySelector('[data-credit-batch-total]')?.textContent==='1,55 €';"))
                assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
                click("#locale option[value='en']")
                eventually(lambda: js("return document.querySelector('[data-credit-batch-total]')?.textContent==='€1.55';"))
                print("Browser combined credit review passed: limit, exact cents and bilingual mobile view")
                print("Browser credit passed: linked TEST source, full quantity selection and saving a draft")
            else:
                eventually(lambda: js("return document.querySelector('#credits .credit-source-picker')?.textContent.includes('No booked invoices');"))
                assert js("return !document.querySelector('#credits .credit-modes');")
                print("Browser credit passed: no TEST mode when disabled")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")

            open_workspace("contracts")
            eventually(lambda: js("return document.querySelector('#contracts').closest('[hidden]')===null;"))
            click("//section[@id='contracts']//header/button[normalize-space(.)='New contract']", "xpath")
            type_text('#contracts input[maxlength="160"]', "Browser support agreement")
            click(f"//section[@id='contracts']//form//select[@required]/option[normalize-space(.)='{buyer}']", "xpath")
            type_text("#contracts .line-card textarea", "Annual support session")
            type_text("#contracts .line-card input:not([type=number])", "h")
            field=find("//section[@id='contracts']//label[contains(.,'Unit price')]/input","xpath")
            call("POST",field+"/value",{"text":"\ue009a\ue00025"})
            click("#contracts .contract-toggle input")
            click("#contracts button[type=submit]")
            eventually(lambda: js("return [...document.querySelectorAll('#contracts [role=status]')].some(e=>e.textContent==='Contract saved.');"))
            click("//section[@id='contracts']//button[normalize-space(.)='Generate due drafts']", "xpath")
            eventually(lambda: js("return document.querySelector('#contracts .contract-run-status')?.textContent.includes('New drafts: 1');"))
            click("#contracts .contract-runs a")
            eventually(lambda: js("return document.querySelector('#invoice-drafts .line-card textarea')?.value==='Annual support session';"))
            assert js("return document.querySelector('nav [aria-current=page]').getAttribute('href') === '#invoice-drafts';")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser contract passed: create, activate, generate and open the invoice draft on mobile")

            open_workspace("finance")
            eventually(lambda: js("return document.querySelector('#finance').closest('[hidden]')===null;"))
            if finance_source:
                click("//section[@id='finance']//button[normalize-space(.)='Test invoices']", "xpath")
                click("//section[@id='finance']/header/button[normalize-space(.)='Record a receipt']", "xpath")
                click(f"//section[@id='finance']//form//select[@required]/option[normalize-space(.)='{buyer}']", "xpath")
                type_text("#finance .finance-fields input[inputmode=decimal]", "0.20")
                click("//section[@id='finance']//button[normalize-space(.)='Add allocation']", "xpath")
                click(f"#finance .finance-allocation select option[value='{finance_source}']")
                type_text("#finance .finance-allocation input", "0.20")
                click("#finance .finance-form button[type=submit]")
                eventually(lambda: js("return [...document.querySelectorAll('#finance [role=status]')].some(e=>e.textContent==='Receipt recorded.');"))
                assert js("return document.querySelector('#finance .finance-selected').textContent.includes('€0.20');")
                print("Browser finance passed: recorded a TEST receipt and allocated part of an invoice")
            else:
                eventually(lambda: js("return document.querySelector('#finance').textContent.includes('No receivables to show.');"))
                assert js("return !document.querySelector('#finance .credit-modes');")
                print("Browser finance passed: TEST receipts are unavailable by default")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            open_workspace("expenses")
            eventually(lambda: js("return document.querySelector('#expenses').closest('[hidden]')===null;"))
            click("//section[@id='expenses']//button[normalize-space(.)='New category']", "xpath")
            category_name = "#expense-category-editor input"
            type_text(category_name, "Browser equipment")
            eventually(lambda: js("""
                const input=document.querySelector('#expense-category-editor input');
                return input?.value==='Browser equipment' && input.checkValidity() && !input.disabled;
            """))
            # Submit from the field so a late mobile ledger layout shift cannot move the button.
            type_text(category_name, "\ue007")
            eventually(lambda: js("return [...document.querySelectorAll('#expenses [role=status]')].some(e=>e.textContent==='Category saved.');"))
            click("//section[@id='expenses']/header/button[normalize-space(.)='New expense']", "xpath")
            click("//select[@id='expense-supplier']/option[normalize-space(.)='Browser Supplier']", "xpath")
            click("//select[@id='expense-category']/option[normalize-space(.)='Browser equipment']", "xpath")
            type_text("#expense-number", "BROWSER-55")
            type_text("#expense-description", "Browser expense sample")
            type_text("#expense-amount", "27,19")
            click("#expense-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#expenses .expense-total')?.textContent==='€27.19';"))
            from expense_smoke import PNG
            with tempfile.TemporaryDirectory() as tmp:
                photo = Path(tmp) / "browser-receipt.png"
                photo.write_bytes(PNG)
                type_text("#expense-file", str(photo))
                click("#expenses .expense-upload button")
                eventually(lambda: js("return document.querySelector('#expenses .expense-files a')?.textContent==='browser-receipt.png';"))
            downloaded = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1];
                const link=document.querySelector('#expenses .expense-files a');
                fetch(link.href).then(async r=>done([r.status,r.headers.get('content-disposition'),(await r.arrayBuffer()).byteLength]))
                    .catch(e=>done([String(e)]));
            """, "args":[]})
            assert downloaded[0]==200 and downloaded[1].startswith('attachment;') and downloaded[2]==len(PNG), downloaded
            type_text("#expense-search", "BROWSER-55")
            eventually(lambda: js("return document.querySelector('#expenses .expense-list .document-row')?.innerText.includes('BROWSER-55');"))
            from zipfile import ZipFile
            with tempfile.TemporaryDirectory() as download_dir:
                call("POST", root+"/goog/cdp/execute", {"cmd":"Page.setDownloadBehavior",
                    "params":{"behavior":"allow","downloadPath":download_dir}})
                year_filter="#expenses .expense-filters input[aria-label='Document year']"
                type_text(year_filter, "20")
                assert js("return document.querySelector('#expense-xlsx').disabled;")
                assert js("return document.querySelector('#expense-xlsx-hint').textContent.includes('1900');")
                type_text(year_filter, "\ue009a\ue000\ue003")
                click("#expense-xlsx")
                book = Path(download_dir) / "mybiz-expenses-active-en.xlsx"
                eventually(book.is_file)
                with ZipFile(book) as saved_book:
                    sheet = saved_book.read("xl/worksheets/sheet1.xml")
                    assert b"BROWSER-55" in sheet and b"27.19" in sheet and b"SUP-011" not in sheet
                    assert b"browser-receipt.png" not in sheet
            click("//section[@id='expenses']//button[normalize-space(.)='Archive expense']", "xpath")
            answer_confirmation(True)
            eventually(lambda: js("return document.querySelector('#expenses .expense-summary .pill')?.textContent==='Archived';"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#expenses h1').textContent==='Stroški';"))
            assert js("return document.querySelector('#expenses .expense-total').textContent==='27,19 €';")
            assert js("return document.querySelector('#expense-xlsx').textContent.trim()==='Prenesi Excel';")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser expenses passed: create, attach, search, archive and download filtered XLSX, bilingual at 390px")
            open_workspace("assets")
            eventually(lambda: js("return document.querySelector('#assets')?.closest('[hidden]')===null && document.querySelector('#asset-heading').innerText==='Osnovna sredstva';"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#asset-heading').innerText==='Fixed assets';"))
            click("//section[@id='assets']/header/button[normalize-space(.)='New asset']", "xpath")
            type_text("#asset-description", "Browser studio display")
            type_text("#asset-amount", "125,99")
            type_text("#asset-editor input[type=search]", "BROWSER-55")
            click("//select[@id='asset-expense']/option[contains(.,'BROWSER-55') and contains(.,'archived')]", "xpath")
            assert js("return document.querySelector('#asset-reference').value==='BROWSER-55';")
            click("#asset-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#assets .expense-total')?.textContent==='€125.99';"))
            click("#assets .asset-movements a")
            eventually(lambda: js("return document.querySelector('#expenses .expense-summary h2')?.textContent==='Browser expense sample' && location.hash.startsWith('#expenses/');"))
            assert js("return document.querySelector('#expenses .expense-files a')?.textContent==='browser-receipt.png';")
            open_workspace("assets")
            eventually(lambda: js("return document.querySelector('#assets').closest('[hidden]')===null;"))
            click("//section[@id='assets']//button[normalize-space(.)='Record cost increase']", "xpath")
            type_text("#asset-amount", "14.01")
            type_text("#asset-reference", "UPGRADE-11")
            click("#asset-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#assets .expense-total')?.textContent==='€140.00';"))
            click("//section[@id='assets']//button[normalize-space(.)='Record disposal']", "xpath")
            type_text("#asset-reference", "DISPOSE-12")
            click("#asset-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#assets .expense-summary .pill')?.textContent==='Disposed';"))
            type_text("#asset-search", "DISPOSE-12")
            click("#asset-status option[value=DISPOSED]")
            eventually(lambda: js("return document.querySelector('#assets .expense-list .document-row')?.innerText.includes('Browser studio display');"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#assets')?.closest('[hidden]')===null && document.querySelector('#asset-heading').innerText==='Osnovna sredstva';"))
            assert js("return document.querySelector('#assets .expense-total')?.textContent==='140,00 €';")
            assert js("return document.querySelectorAll('#assets .asset-movements li').length===3;")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser fixed assets passed: acquisition, archived supplier invoice navigation, cost increase and disposal on a bilingual 390px viewport")
            js("""window.mybizDashboardFetch=window.fetch;
                window.fetch=(input,init)=>typeof input==='string' && input.includes('/reports/annual?year=')
                    ? Promise.resolve(new Response(null,{status:503})) : window.mybizDashboardFetch(input,init);""")
            open_workspace("overview")
            eventually(lambda: js("return !!document.querySelector('#business-snapshot [role=alert]');"))
            assert js("return !document.querySelector('#business-snapshot [data-snapshot-total]');")
            eventually(lambda: js("return document.querySelector('#receivable-snapshot [data-receivable=outstanding]')?.textContent==='0,00 €';"))
            js("window.fetch=window.mybizDashboardFetch;delete window.mybizDashboardFetch;")
            click("#business-snapshot button")
            eventually(lambda: js("return document.querySelectorAll('#business-snapshot [data-snapshot-total]').length===3;"))
            snapshot=call("POST",root+"/execute/async",{"script":"""
                const done=arguments[arguments.length-1], pane=document.querySelector('#business-snapshot');
                fetch('/api/v1/auth/me').then(r=>r.json()).then(session=>
                    fetch('/api/v1/organizations/'+session.organizations[0].id+'/reports/annual?year='+pane.dataset.year)
                ).then(r=>r.json()).then(data=>{
                    const fmt=(value)=>{
                        const [main,cents]=value.split('.');
                        return BigInt(main).toLocaleString('sl-SI')+','+cents+' €';
                    };
                    done(Object.keys(data.totals).every(k=>
                        pane.querySelector('[data-snapshot-total='+k+']').textContent===fmt(data.totals[k])));
                }).catch(e=>done([String(e)]));
            ""","args":[]})
            assert snapshot is True,snapshot
            assert js("return document.querySelector('#business-snapshot').textContent.includes('To niso davčni prihodki');")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#business-snapshot-heading').textContent==='This year’s activity';"))
            assert js("return document.querySelector('#business-snapshot [data-snapshot-total=received]').textContent.startsWith('€');")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#business-snapshot-heading').textContent==='Letošnje poslovanje';"))
            print("Browser business snapshot passed: organizational totals, failure and retry, bilingual mobile layout")
            click(".start-grid a[href='#reports']")
            eventually(lambda: js("return document.querySelector('#annual-heading').innerText==='Letni pregled';"))
            eventually(lambda: js("return !!document.querySelector('#reports a[download]');"))
            initial_export=js("return document.querySelector('#reports a[download]').getAttribute('href');")
            replace_text("#report-year","2e3")
            click("#reports button[type=submit]")
            eventually(lambda: js("return document.querySelector('#report-year-error')?.textContent.includes('štirimestno');"))
            assert js("""return document.activeElement.id==='report-year'
                && document.querySelector('#report-year').getAttribute('aria-invalid')==='true';""")
            assert js("return document.querySelector('#reports a[download]').getAttribute('href');")==initial_export
            replace_text("#report-year","2025")
            assert js("return document.querySelector('#report-year').value==='2025';")
            call("POST", find("#report-year") + "/value", {"text":"\ue007"})
            eventually(lambda: js("""return document.querySelector('#reports [data-total=received]')?.textContent==='23,00 €'
                && document.querySelector('#reports a[download]').href.includes('year=2025');"""))
            assert js("return !document.querySelector('#report-year-error');")
            click("#reports button[aria-label='Prejšnje leto']")
            eventually(lambda: js("""return document.querySelector('#report-year').value==='2024'
                && document.querySelector('#reports a[download]')?.href.includes('year=2024');"""))
            click("#reports button[aria-label='Naslednje leto']")
            eventually(lambda: js("""return document.querySelector('#report-year').value==='2025'
                && document.querySelector('#reports [data-total=received]')?.textContent==='23,00 €';"""))
            assert js("return document.querySelector('#reports [data-total=recordedExpenses]').textContent==='40,15 €';")
            assert js("return document.querySelector('#reports [data-total=invoiced]').textContent==='0,00 €';")
            assert js("return document.querySelectorAll('#reports tbody tr').length===12 && document.querySelector('#reports tbody tr[data-month=\"1\"]').textContent.includes('22,39 €');")
            assert js("return document.querySelector('#reports .report-notice').textContent.includes('To ni davčni obračun');")
            csv_check = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1];
                fetch(document.querySelector('#reports a[download]').href)
                    .then(async r=>done([r.headers.get('content-disposition'),(await r.text()).includes('Skupaj;0,00;23,00;40,15')]))
                    .catch(e=>done([String(e)]));
            """, "args":[]})
            assert csv_check[0].startswith("attachment;") and csv_check[1], csv_check
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#annual-heading').innerText==='Annual overview';"))
            assert js("return document.querySelector('#reports [data-total=received]').textContent==='€23.00';")
            xlsx_check = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1], link=document.querySelector('#reports a[href*="/xlsx?"]');
                if(!link){done(['Missing Excel link']);return;}
                fetch(link.href).then(async r=>{const b=new Uint8Array(await r.arrayBuffer());
                    done([link.textContent.trim(),link.hasAttribute('download'),r.status,
                      r.headers.get('content-disposition'),b[0]===80&&b[1]===75]);
                }).catch(e=>done([String(e)]));
            """, "args":[]})
            assert xlsx_check==["Download Excel",True,200,'attachment; filename="mybiz-2025-business-en.xlsx"',True],xlsx_check

            def verify_annual_print(lang, title, warning, totals):
                original = call("GET", root + "/window")
                prior = set(call("GET", root + "/window/handles"))
                click("#annual-print-open")
                opened = eventually(lambda: list(set(call("GET", root + "/window/handles")) - prior))
                assert len(opened) == 1
                call("POST", root + "/window", {"handle": opened[0]})
                try:
                    eventually(lambda: js("return !!document.querySelector('#annual-print-command');"))
                    view = js("""return {
                        lang:document.documentElement.lang, title:document.title,
                        warning:document.querySelector('aside').textContent,
                        rows:document.querySelectorAll('tbody tr').length,
                        totals:[...document.querySelectorAll('tfoot td')].map(e=>e.textContent),
                        independent:window.opener===null,
                        external:document.querySelectorAll('a,link,img,iframe,script').length
                    };""")
                    assert view["lang"] == lang and view["title"] == title, view
                    assert warning in view["warning"] and view["rows"] == 12 and view["totals"] == totals, view
                    assert view["independent"] and view["external"] == 0, view
                    result = call("POST", root + "/goog/cdp/execute",
                        {"cmd":"Page.printToPDF", "params":{"preferCSSPageSize":True}})
                    pdf = base64.b64decode(result["data"], validate=True)
                    assert pdf.startswith(b"%PDF-") and len(pdf) > 1000
                    if shutil.which("pdftotext"):
                        printed = subprocess.run(["pdftotext","-","-"],input=pdf,check=True,capture_output=True).stdout.decode()
                        assert warning in printed and title in printed and all(value in printed for value in totals), printed
                        assert "Print / save PDF" not in printed and "Natisni / shrani PDF" not in printed
                finally:
                    call("DELETE", root + "/window")
                    call("POST", root + "/window", {"handle":original})

            verify_annual_print("en", "Annual overview · 2025", "Not a tax return", ["€0.00","€23.00","€40.15"])
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#annual-heading').innerText==='Letni pregled';"))
            verify_annual_print("sl", "Letni pregled · 2025", "To ni davčni obračun", ["0,00 €","23,00 €","40,15 €"])
            js("window.mybizTestOpen=window.open;window.open=()=>null;")
            click("#annual-print-open")
            eventually(lambda: js("return document.querySelector('#reports [role=alert]')?.textContent.includes('pojavna okna');"))
            js("window.open=window.mybizTestOpen;delete window.mybizTestOpen;")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#annual-heading').innerText==='Annual overview';"))
            click("#reports button[aria-label='Previous year']")
            eventually(lambda: js("return document.querySelector('#reports [data-total=received]')?.textContent==='€10.11';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser annual report passed: choose year, separate totals, monthly rows, localized CSV, Excel and PDF print views, blocked pop-ups and mobile layout")
            eventually(lambda: js("return document.querySelector('#annual-target-amount')?.value==='';"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#annual-target-heading')?.textContent==='Letni cilj izdanih računov';"))
            type_text("#annual-target-amount","2,001")
            click("#annual-invoice-target button[type=submit]")
            eventually(lambda: js("return document.querySelector('#annual-target-amount').getAttribute('aria-invalid')==='true';"))
            replace_text("#annual-target-amount","12,34")
            click("#annual-invoice-target button[type=submit]")
            eventually(lambda: js("return document.querySelector('[data-plan-target]')?.textContent==='12,34 €' && document.querySelector('[data-plan-remainder]')?.textContent==='12,34 €';"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('[data-plan-remainder]')?.textContent==='€12.34';"))
            replace_text("#annual-target-amount","80")
            click("#reports button[aria-label='Next year']")
            assert answer_confirmation(False)["title"]=="Discard changes"
            assert js("return document.querySelector('#report-year').value==='2024' && document.querySelector('#annual-target-amount').value==='80';")
            click("#reports button[aria-label='Next year']")
            answer_confirmation(True)
            eventually(lambda: js("return document.querySelector('#report-year').value==='2025' && document.querySelector('[data-plan-target]')?.textContent==='€0.00';"))
            click("#reports button[aria-label='Previous year']")
            eventually(lambda: js("return document.querySelector('#report-year').value==='2024' && document.querySelector('[data-plan-target]')?.textContent==='€12.34';"))
            click("//section[@id='annual-invoice-target']//button[normalize-space(.)='Remove target']", "xpath")
            assert answer_confirmation(True)["title"]=="Clear target"
            eventually(lambda: js("return document.querySelector('#annual-target-message')?.textContent==='Target removed.';"))
            assert js("return !document.querySelector('[data-plan-target]') && document.querySelector('#reports [data-total=received]').textContent==='€10.11' && document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser annual target passed: bilingual decimal input, exact comparison, unsaved-year guard, persistence, clear and unchanged actuals")
            click("nav a[href='#tax-review']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Annual FURS review';"))
            field = find("#tax-year")
            call("POST", field + "/clear", {})
            type_text("#tax-year", "2024")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2024-01-01';"))
            assert js("return document.querySelector('#tax-accountingRevenue').value==='' && document.querySelector('#tax-inputs button[value=reviewed]').disabled;")
            assert js("""return document.querySelector('#tax-disclosure-choice').value==='NONE'
                && !document.querySelector('#tax-disclosure-optional-note').open
                && !document.querySelector('#tax-disclosure-add');""")
            click("#tax-insurance option[value=OTHER_OR_CHANGED]")
            type_text("#tax-accountingRevenue", "680,20")
            type_text("#tax-revenueSource", "Sample reconciled revenue")
            for bad_year in ("2e3", "02024", "9999"):
                replace_text("#tax-year", bad_year)
                call("POST", find("#tax-year") + "/value", {"text":"\ue007"})
                eventually(lambda: js("""return document.querySelector('#tax-year-error')?.textContent.includes('four-digit')
                    && document.activeElement.id==='tax-year';"""))
                assert js("""return document.querySelector('#tax-year').getAttribute('aria-describedby')==='tax-year-error'
                    && document.querySelector('#tax-year').getAttribute('aria-invalid')==='true'
                    && document.querySelector('#tax-period-start').value==='2024-01-01'
                    && document.querySelector('#tax-accountingRevenue').value==='680,20'
                    && document.querySelector('#tax-revenueSource').value==='Sample reconciled revenue';""")
            replace_text("#tax-year", "2025")
            click("#tax-review .report-controls button")
            answer_confirmation(False, escape=True)
            eventually(lambda: js("""return document.querySelector('#tax-year').value==='2024'
                && !document.querySelector('#tax-year-error')
                && document.querySelector('#tax-accountingRevenue').value==='680,20';"""))
            click("//div[@id='revenue-evidence']//button[normalize-space(.)='Add external item']", "xpath")
            type_text("#revenue-ref-0", "EVIDENCE-24")
            type_text("#revenue-amount-0", "680,20")
            type_text("#revenue-note-0", "Sample source outside MyBiz")
            assert js("return document.querySelector('#revenue-evidence [data-evidence-total]').textContent==='€680.20';")
            click("//div[@id='revenue-evidence']//button[normalize-space(.)='Use total in revenue field']", "xpath")
            assert js("return document.querySelector('#tax-accountingRevenue').value==='680.20';")

            # The first response is lost only after PostgreSQL commits.
            # An unchanged retry must reuse the exact request and revision.
            js("""const fetch=window.fetch;
                window.mybizDddSaveAttempts=[];
                window.mybizDddSaveFetch=fetch;
                window.fetch=async (input,init)=>{
                    if(typeof input!=='string' || init?.method!=='PUT' ||
                        !/[/]tax[/]annual-review[/]2024[/]revisions[/]/.test(input))return fetch(input,init);
                    const response=await fetch(input,init);
                    const body=await response.clone().json();
                    window.mybizDddSaveAttempts.push({url:input,body:init.body,status:response.status,revision:body.revision});
                    if(window.mybizDddSaveAttempts.length===1 && response.ok)throw new TypeError('Synthetic lost save response');
                    return response;
                }; """)
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("""return document.querySelector('#tax-review .feedback.error')?.textContent
                    .includes('Could not load or save the inputs.') && window.mybizDddSaveAttempts.length===1; """))
            assert js("""return document.querySelector('#revenue-ref-0').value==='EVIDENCE-24'
                && document.querySelector('#tax-accountingRevenue').value==='680.20'
                && !document.querySelector('#tax-inputs button[value=draft]').disabled; """)
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-review .feedback.success')?.textContent==='Draft saved.';"))
            assert js("""const [first,retry]=window.mybizDddSaveAttempts;
                return window.mybizDddSaveAttempts.length===2 && first.url===retry.url && first.body===retry.body
                    && first.status===200 && retry.status===200 && first.revision===1 && retry.revision===1
                    && JSON.parse(first.body).inputs.disclosure.choice==='NONE'
                    && JSON.parse(first.body).inputs.disclosure.source==='' && JSON.parse(first.body).reviewed===false; """)
            eventually(lambda: js("return document.querySelectorAll('#tax-review .tax-history li').length===1;"))
            js("window.fetch=window.mybizDddSaveFetch;delete window.mybizDddSaveFetch;delete window.mybizDddSaveAttempts;")
            print("Browser annual review retry passed: lost response, exact request reuse, and one saved revision.")
            click("#tax-regime option[value=NORMIRANI]")
            click("#tax-insurance option[value=PART_TIME]")
            assert js("""return !document.querySelector('#tax-bookkeeping-notes').open
                && !document.querySelector('#tax-advance-options').open
                && !document.querySelector('#tax-extra-revenue').open;""")
            type_text("#tax-advancesAssessed", "0")
            open_details("#tax-bookkeeping-notes")
            type_text("#tax-advancesPaid", "12,20")
            assert js("""return document.querySelector('#tax-print-open').disabled
                && document.querySelector('#tax-print-unsaved').textContent.includes('Save changes');""")
            open_details("#tax-bookkeeping-notes")
            type_text("#tax-contributionsRecorded", "34,50")
            open_details("#tax-bookkeeping-notes")
            type_text("#tax-reconciliationSource", "Sample advances and contributions")
            assert js("return !document.querySelector('#tax-confirm').disabled && document.querySelector('#tax-inputs button[value=reviewed]').disabled;")
            click("#tax-disclosure-choice option[value=DECLARED]")
            click("#tax-disclosure-add")
            type_text("#tax-review [data-disclosure=name]", "Sample employer")
            type_text("#tax-review [data-disclosure=id]", "10000001")
            type_text("#tax-review [data-disclosure=amount]", "10,25")
            type_text("#tax-review [data-disclosure=source]", "Synthetic source")
            assert js("return document.querySelector('#tax-confirm').disabled;")
            click("#tax-review [data-disclosure=kind] option[value=C]")
            assert js("return document.querySelector('#tax-disclosure-total').textContent==='10.25 EUR';")
            open_details("#tax-extra-revenue")
            type_text("#tax-adjustment", "0")
            open_details("#tax-extra-revenue")
            click("#tax-directional")
            assert js("return document.querySelector('#tax-confirm').disabled;")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-decreases", "0,30")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-increases", "0,40")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-source", "Synthetic separate adjustment source")
            assert js("return document.querySelector('#tax-confirm').disabled && document.querySelector('.tax-blockers').textContent.includes('do not match');")
            call("POST",find("#tax-directional-increases")+"/clear",{})
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-increases", "0,3")
            eventually(lambda: js("return !document.querySelector('#tax-confirm').disabled;"))
            click("#tax-confirm")
            click("#tax-inputs button[value=reviewed]")
            eventually(lambda: js("return document.querySelector('#tax-inputs [data-tax-status]')?.textContent==='Inputs reviewed';"))
            click("//section[@id='tax-review']//ul[@class='tax-history']//button[contains(.,'Revision 1')]", "xpath")
            eventually(lambda: js("return document.querySelector('#tax-inputs fieldset')?.disabled&&document.querySelector('#tax-advancesPaid')?.value==='';"))
            assert js("return document.querySelector('#revenue-ref-0').value==='EVIDENCE-24' && document.querySelector('#revenue-evidence [data-evidence-total]').textContent==='€680.20';")
            assert js("return !document.querySelector('#tax-directional').checked && !document.querySelector('#tax-directional-increases');")
            def assert_ddd_download(state, title, year, availability):
                assert js("""const card=document.querySelector('#tax-ddd-download');
                    const [state,title,year,availability]=arguments;
                    return !!card && card.querySelector('h2').textContent===title
                        && card.querySelector('header p').textContent===year
                        && card.textContent.includes(availability)
                        && !!card.querySelector('[data-ddd-preparation="'+state+'"]')
                        && !card.querySelector('a,button,form,[download]');
                """, state,title,str(year),availability)
            assert_ddd_download("historical", "DDD-DDD download (XML)", 2024, "does not have a verified export")
            assert js("return document.querySelectorAll('.tax-readiness li').length>0 && !document.querySelector('.tax-readiness li button');")
            def verify_tax_print(locale, title, revision, warning, required, missing):
                original = call("GET", root + "/window")
                prior = set(call("GET", root + "/window/handles"))
                click("#tax-print-open")
                opened = eventually(lambda: list(set(call("GET", root + "/window/handles")) - prior))
                assert len(opened)==1
                call("POST", root + "/window", {"handle":opened[0]})
                try:
                    eventually(lambda: js("return !!document.querySelector('#tax-print-command') && !!document.querySelector('article');"))
                    report=js("""return {
                        lang:document.documentElement.lang, title:document.title,
                        text:document.querySelector('article').textContent,
                        scriptCount:document.scripts.length,
                        external:document.querySelectorAll('a,link,img,iframe').length,
                        independent:window.opener===null
                    };""")
                    assert report["lang"]==locale and report["title"]==title, report
                    assert all(v in report["text"] for v in [revision,warning,*required]), report
                    assert all(v not in report["text"] for v in missing), report
                    assert report["scriptCount"]==0 and report["external"]==0 and report["independent"], report
                    out=call("POST",root+"/goog/cdp/execute",{"cmd":"Page.printToPDF","params":{"preferCSSPageSize":True}})
                    pdf=base64.b64decode(out["data"],validate=True)
                    assert pdf.startswith(b"%PDF-") and len(pdf)>1000
                    if shutil.which("pdftotext"):
                        text=subprocess.run(["pdftotext","-","-"],input=pdf,check=True,capture_output=True).stdout.decode()
                        for item in [warning,*required]:
                            assert item in text, text
                        assert "Print / save PDF" not in text and "Natisni / shrani PDF" not in text
                finally:
                    call("DELETE",root+"/window")
                    call("POST",root+"/window",{"handle":original})

            verify_tax_print("en","Working annual review printout · 2024","Revision 1 · Draft",
                "Not an official tax return. Do not file.",["680.20 EUR","Not entered"],["12.20 EUR","10000001"])

            click("//section[@id='tax-review']//button[normalize-space(.)='Open latest revision']", "xpath")
            eventually(lambda: js("return document.querySelector('#tax-advancesPaid')?.value==='12.20';"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Letni obračun FURS';"))
            assert js("return document.querySelector('#tax-review .report-notice').textContent.includes('XML za preverjanje');")
            assert_ddd_download("reviewed", "Prenos DDD-DDD (XML)", 2024, "za to davčno leto še nima preverjenega izvoza")
            assert js("return document.querySelector('#tax-disclosure-total').textContent==='10,25 EUR' && document.querySelector('[data-disclosure=id]').value==='10000001';")
            assert js("return document.querySelector('#tax-directional-increases').value==='0.30' && document.querySelector('#tax-directional-decreases').value==='0.30' && document.querySelector('label:has(#tax-directional-decreases)').textContent.includes('Zmanjšanja');")
            click("#tax-compare-open")
            eventually(lambda: js("return document.querySelectorAll('#tax-compare-result tbody tr').length===9;"))
            assert js("""const col=(key)=>[...document.querySelectorAll('[data-tax-change="'+key+'"] td')].map(e=>e.textContent).join('|');
                return col('assessed')==='Ni vneseno|0,00 EUR' && col('paid')==='Ni vneseno|12,20 EUR'
                    && col('increases')==='Ni vneseno|0,30 EUR' && !document.querySelector('[data-tax-change=revenueAmount]')
                    && col('annexFinding')==='Predlog: brez takih prihodkov|Vnosi v pregledu: 1'
                    && col('regime')==='Še ni potrjeno|Dejanski prihodki in normirani odhodki'
                    && col('insurance')==='Drugačen ali spremenjen status|Popoldanski s.p.'
                    && !document.querySelector('#tax-compare-result').textContent.includes('10000001');""")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('[data-tax-change=assessed] td').textContent==='Not entered';"))
            assert js("""return document.querySelector('#tax-compare-result thead').textContent.includes('Revision 1')
                && document.querySelector('[data-tax-change=annexFinding] th').textContent==='Annex 16 finding'
                && document.querySelector('[data-tax-change=annexFinding] td:last-child').textContent==='Entries in review: 1'
                && document.querySelector('[data-tax-change=regime] th').textContent==='Tax regime'
                && document.querySelector('[data-tax-change=regime] td').textContent==='Not confirmed'
                && document.querySelector('[data-tax-change=insurance] td:last-child').textContent==='Part-time sole proprietor';""")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('[data-tax-change=assessed] td').textContent==='Ni vneseno';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            verify_tax_print("sl","Delovni izpis letnega pregleda · 2024","Različica 2 · Podatki pregledani",
                "Ni uradni obračun in ni za oddajo.",["680,20 EUR","0,00 EUR","12,20 EUR"],["10000001","Sample employer"])
            js("window.mybizTestOpen=window.open;window.open=()=>null;")
            click("#tax-print-open")
            eventually(lambda: js("return document.querySelector('#tax-review [role=alert]')?.textContent.includes('pojavna okna');"))
            js("window.open=window.mybizTestOpen;delete window.mybizTestOpen;")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            assert js("return document.querySelector('#tax-ddd-map [data-ddd-unmapped]')!==null;")
            replace_text("#tax-year", "2026.0")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-year-error')?.textContent.includes('štirimestno');"))
            assert js("return document.querySelector('#tax-period-start').value==='2024-01-01' && document.activeElement.id==='tax-year';")
            replace_text("#tax-year", "2026")
            call("POST", find("#tax-year") + "/value", {"text":"\ue007"})
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2026-01-01';"))
            assert js("return !document.querySelector('#tax-year-error');")
            assert js("return !document.querySelector('#tax-amount-comparison');")
            assert_ddd_download("draft", "Prenos DDD-DDD (XML)", 2026, "še preverjamo pravila")
            assert js("return document.querySelectorAll('#tax-ddd-map [data-ddd-field]').length===4;")
            assert js("return document.querySelector('#tax-ddd-map [data-ddd-field=\"2\"] dd').textContent==='Ni vneseno';")
            revenue_blocker="[data-review-blocker='REVENUE_AND_SOURCE_REQUIRED']"
            click(revenue_blocker)
            assert js("return document.activeElement.id==='tax-accountingRevenue' && location.hash==='#tax-review';")
            type_text("#tax-accountingRevenue", "680,20")
            type_text(revenue_blocker, "\ue007")
            assert js("return document.activeElement.id==='tax-revenueSource' && document.querySelector('#tax-accountingRevenue').value==='680,20';")
            assert js("return document.querySelector('#tax-disclosure-choice').value==='NONE';")
            click("#tax-disclosure-choice option[value='']")
            disclosure_blocker="[data-review-blocker='DISCLOSURE_REQUIRED']"
            click(disclosure_blocker)
            assert js("return document.activeElement.id==='tax-disclosure-choice';")
            click("[data-review-blocker='RECONCILIATION_REQUIRED']")
            assert js("return document.activeElement.id==='tax-advancesAssessed';")
            open_details("#tax-extra-revenue")
            type_text("#tax-adjustment", "-5")
            open_details("#tax-bookkeeping-notes")
            type_text("#tax-advancesPaid", "12,20")
            assert_ddd_download("unsaved", "Prenos DDD-DDD (XML)", 2026, "še preverjamo pravila")
            assert js("return ['2','3','25'].every(k=>document.querySelector('[data-ddd-field=\"'+k+'\"] dd').textContent==='Ni vneseno');")
            open_details("#tax-extra-revenue")
            click("#tax-directional")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-decreases", "5")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-increases", "0")
            open_details("#tax-extra-revenue")
            type_text("#tax-directional-source", "Synthetic 2026 adjustment evidence")
            assert js("return !document.querySelector('[data-review-blocker=DIRECTIONAL_ADJUSTMENT_INCOMPLETE]');")
            type_text("#tax-advancesAssessed", "0")
            assert js("""return [...document.querySelectorAll('#tax-ddd-map dd')].map(e=>e.textContent).join('|')==='680,20 EUR|5,00 EUR|0,00 EUR|0,00 EUR'
                    && document.querySelector('#tax-ddd-map').textContent.includes('Neshranjeni vnosi')
                    && !document.querySelector('#tax-ddd-map').textContent.includes('12,20');""")
            assert js("return document.querySelector('[data-ddd-field=\"25\"] [data-ddd-source]').textContent==='Manjka vir';")
            open_details("#tax-advance-options")
            click("#tax-advance-evidence")
            type_text("#tax-advance-source", "Synthetic annual advances decision")
            assert js("return document.querySelector('[data-ddd-field=\"25\"] [data-ddd-source]').textContent.includes('obdobje podlage');")
            click("#tax-advance-copy-period")
            assert js("return document.querySelector('[data-ddd-field=\"25\"] [data-ddd-source]').textContent==='Vir je vnesen';")
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-ddd-map')?.textContent.includes('Shranjena različica 1');"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#tax-ddd-map-heading')?.textContent==='DDD-DDD form reference';"))
            assert js("return [...document.querySelectorAll('#tax-ddd-map dd')].map(e=>e.textContent).join('|')==='680.20 EUR|5.00 EUR|0.00 EUR|0.00 EUR';")
            assert js("return document.querySelector('[data-ddd-field=\"25\"] [data-ddd-source]').textContent==='Source entered' && document.querySelector('#tax-advance-periodEnd').value==='2026-12-31';")
            assert js("""return document.querySelector('#tax-calendar-start time').dateTime==='2026-02-01'
                && document.querySelector('#tax-calendar-start-title').textContent.includes('Start from the obligations calendar')
                && !!document.querySelector('[data-review-blocker=FIRST_YEAR_START_MISMATCH]');""")
            click("#tax-use-calendar-start")
            assert js("""return document.querySelector('#tax-period-start').value==='2026-02-01'
                && document.querySelector('#tax-advance-periodStart').value==='2026-01-01'
                && document.querySelector('#tax-period-end').value==='2026-12-31'
                && !document.querySelector('[data-review-blocker=FIRST_YEAR_START_MISMATCH]')
                && !!document.querySelector('[data-review-blocker=ASSESSED_EVIDENCE_PERIOD_MISMATCH]')
                && !!document.querySelector('[data-review-blocker=REGULAR_YEAR_REQUIRED]')
                && document.querySelector('button[value=reviewed]').disabled;""")
            click("#tax-advance-copy-period")
            click("#tax-disclosure-choice option[value=DECLARED]")
            click("#tax-disclosure-add")
            annex_name="#tax-review [data-disclosure=name]"
            at_limit="Ž"+"A"*92
            type_text(annex_name,at_limit)
            assert js("return !document.querySelector('[data-disclosure-name-limit]');")
            type_text(annex_name,"X")
            assert js("""const input=document.querySelector('[data-disclosure=name]');
                return input.value.length===94 && document.getElementById(input.getAttribute('aria-describedby'))
                 .textContent.includes('up to 93 characters');""")
            type_text("#tax-review [data-disclosure=id]","10000002")
            type_text("#tax-review [data-disclosure=amount]","1,50")
            type_text("#tax-review [data-disclosure=source]","Synthetic longer legal name evidence")
            click("#tax-review [data-disclosure=kind] option[value=B]")
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-ddd-map')?.textContent.includes('Saved revision 2');"))
            click("#tax-compare-open")
            eventually(lambda: js("return document.querySelectorAll('#tax-compare-result tbody tr').length===3;"))
            assert js("""const dateRow=(key)=>document.querySelector('[data-tax-change="'+key+'"]');
                const dates=(row)=>[...row.querySelectorAll('time')].map(e=>e.dateTime).join('|');
                const start=dateRow('periodStart'), assessment=dateRow('assessmentStart');
                return dates(start)==='2026-01-01|2026-02-01' && dates(assessment)===dates(start)
                    && start.querySelector('th').textContent==='Return period start'
                    && assessment.querySelector('th').textContent==='Advance assessment period start'
                    && start.querySelector('time').textContent==='1 Jan 2026';""")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('[data-tax-change=periodStart] th')?.textContent==='Začetek obračuna';"))
            assert js("return document.querySelector('[data-tax-change=assessmentStart] time').dateTime==='2026-01-01';")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('[data-tax-change=periodStart] th')?.textContent==='Return period start';"))
            click("#tax-compare-open")
            assert js("return document.querySelector('#tax-compare-result').hidden;")

            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            call("POST",find("#tax-year")+"/clear",{})
            type_text("#tax-year", "2027")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2027-01-01';"))
            assert js("return document.querySelector('#tax-ddd-map [data-ddd-provisional]').textContent.includes('not confirmed for 2027') && document.querySelectorAll('#tax-ddd-map [data-ddd-field]').length===4 && !document.querySelector('#tax-ddd-map [download]');")
            click("#tax-regime option[value=NORMIRANI]")
            click("#tax-insurance option[value=PART_TIME]")
            replace_text("#tax-accountingRevenue","14400")
            type_text("#tax-revenueSource","Synthetic preview revenue")
            type_text("#tax-advancesAssessed", "0")
            open_details("#tax-bookkeeping-notes")
            type_text("#tax-advancesPaid", "12,20")
            open_details("#tax-advance-options")
            click("#tax-advance-evidence")
            type_text("#tax-advance-source", "Synthetic 2027 assessed-advance evidence")
            assert js("return document.querySelector('.tax-blockers').textContent.includes('evidence period');")
            click("#tax-advance-copy-period")
            assert js("return document.querySelector('#tax-advance-periodStart').value==='2027-01-01' && document.querySelector('#tax-advance-periodEnd').value==='2027-12-31';")
            open_details("#tax-advance-options")
            click("#tax-initial-estimate")
            open_details("#tax-advance-options")
            type_text("#tax-initial-estimate-amount","67,89")
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-review [role=alert]')?.textContent.includes('amount and source of the initial estimate');"))
            assert js("return document.activeElement.id==='tax-initial-estimate-source' && document.querySelector('#tax-initial-estimate-amount').value==='67,89';")
            open_details("#tax-advance-options")
            type_text("#tax-initial-estimate-source","Synthetic startup estimate, not the assessment")

            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-review .feedback.success')?.textContent==='Draft saved.';"))
            replace_text("#tax-year", "2024")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2024-01-01';"))
            assert js("return !!document.querySelector('#tax-ddd-map [data-ddd-unmapped]') && !document.querySelector('#tax-ddd-map [data-ddd-field]');")
            replace_text("#tax-year", "2027")
            click("#tax-review .report-controls button")
            eventually(lambda: js("""return document.querySelector('#tax-advance-source')?.value==='Synthetic 2027 assessed-advance evidence'
                && document.querySelector('#tax-advance-periodStart').value==='2027-01-01'
                && document.querySelector('#tax-advancesAssessed').value==='0.00'
                && document.querySelector('#tax-advancesPaid').value==='12.20'
                && document.querySelector('#tax-initial-estimate-amount').value==='67.89'
                && document.querySelector('#tax-initial-estimate-source').value==='Synthetic startup estimate, not the assessment'
                && !document.querySelector('#tax-review .feedback.success');"""))
            assert js("return document.querySelector('#tax-ddd-map [data-ddd-field=\"25\"] dd').textContent==='0.00 EUR' && !document.querySelector('#tax-ddd-map [download]');")
            assert js("return !document.querySelector('#tax-calendar-start');")
            verify_tax_print("en","Working annual review printout · 2027","Revision 1 · Draft",
                "Not an official tax return. Do not file.",["67.89 EUR","0.00 EUR","12.20 EUR","Initial advance estimate"],[])
            click("#tax-disclosure-choice option[value=NONE]")
            open_details("#tax-disclosure-optional-note")
            type_text("#tax-disclosure-none-source","Synthetic Annex finding")
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-review .feedback.success')?.textContent==='Draft saved.';"))
            click("#tax-compare-open")
            eventually(lambda: js("return document.querySelector('[data-tax-change=annexFinding] td:last-child')?.textContent==='No such revenue';"))
            assert js("""const result=document.querySelector('#tax-compare-result');
                return result.querySelectorAll('tbody tr').length===1
                    && result.querySelector('tbody td').textContent==='Suggested: no such revenue'
                    && !result.textContent.includes('Synthetic Annex finding')
                    && !document.querySelector('#tax-ddd-download a[download]');""")
            eventually(lambda: js("return !!document.querySelector('#tax-ddd-preview-download');"))
            with tempfile.TemporaryDirectory() as download_dir:
                call("POST",root+"/goog/cdp/execute",{"cmd":"Page.setDownloadBehavior",
                    "params":{"behavior":"allow","downloadPath":download_dir}})
                click("#tax-ddd-preview-download")
                xml_path=Path(download_dir)/"DDD-DDD-2027-PREVERJANJE-r2.xml"
                eventually(lambda: xml_path.exists() and xml_path.stat().st_size>100)
                import xml.etree.ElementTree as ET
                document=ET.parse(xml_path)
                ns={"d":"http://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd"}
                assert document.find(".//d:PeriodStart",ns).text=="2027-01-01T00:00:00"
                assert document.find(".//d:Att01n/d:E780",ns).text=="728.00"
                assert document.find(".//d:Att01n/d:E830",ns).text=="0.00"
                assert "NOT FOR FILING" in document.find(".//d:ProgramSignature",ns).text
                print("Browser DDD preview: actual unsigned XML download; v11 2027 candidate.")
            open_details("#tax-bookkeeping-notes")
            replace_text("#tax-advancesPaid", "99,90")
            other_save = call("POST", root + "/execute/async", {"args": [], "script": """
                const done=arguments[arguments.length-1];
                (async()=>{
                    const auth=await (await fetch('/api/v1/auth/me')).json();
                    const token=await (await fetch('/api/v1/auth/csrf')).json();
                    const path='/api/v1/organizations/'+auth.organizations[0].id+'/tax/annual-review/2027';
                    const saved=await (await fetch(path,{cache:'no-store'})).json();
                    if(saved.revision!==2)throw Error('wrong fixture revision');
                    const r=await fetch(path+'/revisions/'+crypto.randomUUID(),{
                        method:'PUT',headers:{'Content-Type':'application/json',[token.headerName]:token.token},
                        body:JSON.stringify({expectedRevision:saved.revision,reviewed:false,
                            inputs:{...saved.inputs,revenueSource:'Synthetic other tab source'}})
                    });
                    return r.ok?(await r.json()).revision:r.status;
                })().then(done,e=>done(String(e)));
            """})
            assert other_save == 3, other_save
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("""return document.querySelector('#tax-save-conflict')?.textContent.includes('A newer revision')
                && document.activeElement.id==='tax-save-conflict';"""))
            assert js("""return document.querySelector('#tax-advancesPaid').value==='99,90'
                && document.querySelector('#tax-ddd-download [data-ddd-preparation]').dataset.dddPreparation==='unsaved';""")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#tax-save-conflict')?.textContent.includes('shranjena novejša različica');"))
            click("#tax-open-newer-review")
            assert answer_confirmation(False)["title"]=="Zavrzi spremembe"
            assert js("return document.querySelector('#tax-advancesPaid').value==='99,90' && !!document.querySelector('#tax-save-conflict');")
            click("#tax-open-newer-review")
            answer_confirmation(True)
            eventually(lambda: js("""return document.querySelector('#tax-revenueSource')?.value==='Synthetic other tab source'
                && document.querySelector('#tax-advancesPaid').value==='12.20' && !document.querySelector('#tax-save-conflict');"""))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Annual FURS review';"))
            print("Browser annual review conflict passed: newer saved revision, bilingual warning, cancelled reload and explicit reload.")
            replace_text("#tax-year", "2026")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2026-02-01';"))
            assert js("return document.querySelector('#tax-advance-periodStart').value==='2026-02-01' && !document.querySelector('#tax-use-calendar-start');")
            assert js("return document.querySelector('[data-disclosure=name]').value===arguments[0];",at_limit+"X")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('[data-disclosure-name-limit]')?.textContent.includes('93 znakov');"))
            assert js("return document.querySelector('[data-disclosure=name]').value===arguments[0] && document.documentElement.scrollWidth <= document.documentElement.clientWidth;",at_limit+"X")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('[data-disclosure-name-limit]')?.textContent.includes('93 characters');"))
            click("//section[@id='tax-review']//ul[@class='tax-history']//button[contains(.,'Revision 1')]", "xpath")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2026-01-01';"))
            assert js("return !document.querySelector('#tax-calendar-start') && document.querySelector('#tax-inputs fieldset').disabled;")
            replace_text("#tax-year", "2027")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2027-01-01';"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Letni obračun FURS';"))
            assert js("return document.querySelector('#tax-ddd-map [data-ddd-provisional]').textContent.includes('Za leto 2027 niso potrjene') && !document.querySelector('#tax-ddd-map [download]');")
            assert js("""return document.querySelector('label:has(#tax-advance-evidence)').textContent.includes('podlago za odmerjene')
                && document.querySelector('#tax-advance-source').value==='Synthetic 2027 assessed-advance evidence';""")
            assert js("return document.querySelector('label:has(#tax-initial-estimate-amount)').textContent.includes('Začetna ocena akontacije') && document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            # The later archive workflow links to the reviewed 2024 fixture.
            call("POST",find("#tax-year")+"/clear",{})
            type_text("#tax-year", "2024")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-start')?.value==='2024-01-01' && document.querySelector('#tax-inputs [data-tax-status]')?.textContent==='Podatki pregledani';"))
            print("Browser 2026 Annex name check passed: bilingual warning, whole saved value and no download.")
            print("Browser DDD field reference passed: 2026 and provisional 2027, exact saved inputs, bilingual mobile and no official XML download")
            print("Browser annual tax review passed: choose separate year, save partial and reviewed inputs, inspect protected history, and switch language on mobile")
            click("nav a[href='#catalog']")
            eventually(lambda: js("""return document.querySelector('#catalog-new')?.textContent.trim()==='Nova storitev'
              && document.querySelector('#catalog-list-title')?.textContent==='Seznam storitev'
              && !document.querySelector('#catalog-csv-open') && document.querySelectorAll('.catalog-sections button').length===5;"""))
            click("#catalog-new")
            assert js("return document.activeElement.id==='catalog-name' && !document.querySelector('#catalog-service-options').open;")
            type_text("#catalog-name","Vzorčna pregledna storitev")
            type_text("#catalog-price","14,25")
            click("#catalog-editor button[type=submit]")
            eventually(lambda: js("""return [...document.querySelectorAll('.catalog-service-list li[data-product-code^="ST-"]')].some(item=>
              item.innerText.includes('Vzorčna pregledna storitev') && item.innerText.includes('14,25 EUR'));"""))
            for key, title in (("categories","Kategorije"),("units","Merske enote")):
                click(f"[data-catalog-section={key}]")
                eventually(lambda: js("return document.querySelector('#catalog-list-title')?.textContent===arguments[0];",title))
            click("[data-catalog-section=vat]")
            eventually(lambda: js("return document.querySelector('#catalog-vat-heading')?.textContent==='Stopnje DDV' && !document.querySelector('#catalog-search');"))
            click("[data-catalog-section=transfer]")
            eventually(lambda: js("""const button=document.querySelector('#catalog-csv-open');
                return !!button && button.getClientRects().length>0 && !button.disabled;"""))
            click("#catalog-csv-open")
            assert js("return document.querySelector('#catalog-csv-heading').textContent==='Prenos šifranta storitev';")
            available_units = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1];
                fetch('/api/v1/auth/me').then(r=>r.json()).then(m=>
                  fetch('/api/v1/organizations/'+m.organizations[0].id+'/units')).then(r=>r.json())
                  .then(rows=>done(rows.map(x=>x.symbol))).catch(()=>done([]));
            """, "args":[]})
            assert available_units
            from catalog_csv_smoke import csv_bytes
            with tempfile.TemporaryDirectory() as tmp:
                csv_path=Path(tmp)/"services.csv"
                csv_path.write_bytes(csv_bytes(["MOBILE-CSV","Čas za storitev","Vzorčni opis","",
                                                 available_units[0],"10.1234","0","true"]))
                type_text("#catalog-csv-file",str(csv_path))
                click("#catalog-csv-preview")
                eventually(lambda: js("return document.querySelector('#catalog-csv-result')?.textContent.includes('10,1234 EUR');"))
                assert js("return ![...document.querySelectorAll('.catalog-list')].filter(x=>!x.closest('#catalog-csv-result')).some(x=>x.textContent.includes('MOBILE-CSV'));")
                click("#catalog-csv-import")
                eventually(lambda: js("return document.querySelector('#catalog-csv-imported')?.textContent==='Dodanih storitev: 1';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#catalog-csv-heading').textContent==='Transfer service catalog';"))
            click("[data-catalog-section=products]")
            eventually(lambda: js("return [...document.querySelectorAll('.catalog-list')].some(x=>x.textContent.includes('MOBILE-CSV'));"))
            assert js("return !document.querySelector('#catalog-csv-open') && document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser catalog CSV passed: file selection, Slovenian preview, explicit import and English view on 390px")
            open_details(".catalog-list li[data-product-code='MOBILE-CSV'] .catalog-row-options")
            click(".catalog-list li[data-product-code='MOBILE-CSV'] [data-catalog-action=duplicate]")
            assert js("return document.activeElement.id==='catalog-code' && document.querySelector('#catalog-code').value==='' && document.querySelector('#catalog-price').value==='10.1234';")
            type_text("#catalog-code","MOBILE-CSV")
            assert js("return document.querySelector('#catalog-editor button[type=submit]').disabled && document.querySelector('#catalog-code-error').textContent.includes('already exists');")
            call("POST",find("#catalog-code")+"/clear",{})
            type_text("#catalog-code","MOBILE-CSV-COPY")
            click("#catalog-active")
            click("#catalog-editor button[type=submit]")
            eventually(lambda: js("return !!document.querySelector(\"li[data-product-code='MOBILE-CSV-COPY']\");"))
            click("#catalog-status-filter option[value=archived]")
            type_text("#catalog-search","Cas za storitev")
            assert js("return !document.querySelector(\"li[data-product-code='MOBILE-CSV']\") && !!document.querySelector(\"li[data-product-code='MOBILE-CSV-COPY']\");")
            open_details(".catalog-list li[data-product-code='MOBILE-CSV-COPY'] .catalog-row-options")
            click(".catalog-list li[data-product-code='MOBILE-CSV-COPY'] [data-catalog-action=history]")
            eventually(lambda: js("return document.querySelector('#catalog-price-history [data-price-history-value]')?.textContent==='10.1234 EUR';"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#catalog-price-history [data-price-history-value]')?.textContent==='10,1234 EUR';"))
            assert js("return document.querySelector('#catalog-prices-heading').textContent==='Zgodovina cen' && document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("#locale option[value='en']")
            print("Browser catalog history passed: duplicate starts unsaved with exact price, rejects existing code, filters archive and localizes history on 390px")

            # Exercise the actual catalog picker both before and after repricing.
            def new_from_catalog(expected_price):
                invoice_list()
                click("#invoice-drafts .sales-hero .primary-button")
                assert js("return !!document.querySelector('#invoice-back-to-list') && !document.querySelector('#invoice-search') && !!document.querySelector('#invoice-issue');")
                click(f"//form[@id='invoice-drafts-editor']//select[@required]/option[normalize-space(.)='{buyer}']", "xpath")
                click("//select[@id='invoice-drafts-service']/option[contains(.,'Čas za storitev')]", "xpath")
                chosen = "#invoice-drafts-editor .line-card label:has(input[step='0.0001']):nth-child(3) input"
                eventually(lambda: js("return document.querySelectorAll('#invoice-drafts-editor .line-card').length===1 && document.querySelector(arguments[0])?.value===arguments[1];",chosen,expected_price))
                return chosen

            def pdf_from_selected_invoice():
                reply = call("POST", root+"/execute/async", {"script": """
                    const done=arguments[arguments.length-1];
                    const href=document.querySelector('.booked-invoice a[download]').href;
                    fetch(href).then(async response=>{
                        const bytes=new Uint8Array(await response.arrayBuffer());
                        let data=''; for(const octet of bytes)data+=String.fromCharCode(octet);
                        done([response.status,response.headers.get('content-disposition'),btoa(data)]);
                    }).catch(e=>done([String(e)]));
                """, "args":[]})
                assert reply[0]==200 and reply[1].startswith('attachment;') and 'TEST-' not in reply[1], reply[:2]
                pdf = base64.b64decode(reply[2], validate=True)
                assert pdf.startswith(b"%PDF-")
                return pdf

            click("nav a[href='#invoice-drafts']")
            price_field=new_from_catalog("10.1234")
            replace_text(price_field,"13.46")
            override_name="One-time quoted service override"
            replace_text("#invoice-drafts-editor .line-card textarea",override_name)
            for preset, condition in (
                ("week", "const f=new Date(from+'T00:00:00Z'),t=new Date(to+'T00:00:00Z'); return f.getUTCDay()===1&&t.getUTCDay()===0&&(t-f)===6*86400000;"),
                ("month", "const [y,m]=from.split('-').map(Number); return from.endsWith('-01')&&new Date(Date.UTC(y,m,0)).toISOString().slice(0,10)===to;"),
                ("previousMonth", "const day=new Date(new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date())+'T00:00:00Z'); return new Date(Date.UTC(day.getUTCFullYear(),day.getUTCMonth(),0)).toISOString().slice(0,10)===to;"),
                ("weekToDate", "const f=new Date(from+'T00:00:00Z'),t=new Date(to+'T00:00:00Z'); return to===new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date())&&f.getUTCDay()===1&&t-f>=0&&t-f<7*86400000;"),
                ("monthToDate", "return to===new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Ljubljana'}).format(new Date())&&from===to.slice(0,7)+'-01';"),
                ("custom", "return from<=to;"),
            ):
                click(f"#invoice-service-period option[value={preset}]")
                assert eventually(lambda: js("const from=document.querySelector('#invoice-service-from')?.value,to=document.querySelector('#invoice-service-to')?.value; if(!from||!to)return false; "+condition))
            click("#invoice-service-period option[value=day]")
            eventually(lambda: js("return !document.querySelector('#invoice-service-from');"))
            print("Service period controls passed: calendar week, this month, previous month and a custom range")
            js("""const [issue,,service]=document.querySelectorAll('#invoice-drafts-editor input[type=date]');
                Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(service,issue.value);
                service.dispatchEvent(new Event('input',{bubbles:true}));
                service.dispatchEvent(new Event('change',{bubbles:true}));""")
            if os.environ.get("MYBIZ_LIVE_INVOICE_SMOKE") == "true":
                click("#invoice-service-period option[value=custom]")
                assert js("return !!document.querySelector('#invoice-service-from')?.value && !!document.querySelector('#invoice-service-to')?.value;")
            click("#invoice-drafts button[form=invoice-drafts-editor]")
            eventually(lambda: js("return document.querySelector('#invoice-drafts .feedback.success')?.textContent==='Draft saved.';"))
            catalog_invoice=js("return document.querySelector('#invoice-drafts [data-document-id][aria-pressed=true]').dataset.documentId;")
            catalog_saved=read_invoice(catalog_invoice)
            draft_pdf=call("POST",root+"/execute/async",{"script":"""
                const done=arguments[0], a=document.querySelector('#invoice-drafts a[download][href*="/draft-pdf?"]');
                if(!a || !a.getClientRects().length)return done([false]);
                fetch(a.href).then(r=>done([r.status,r.headers.get('content-type'),a.textContent.trim()]))
                    .catch(e=>done([String(e)]));
            ""","args":[]})
            assert draft_pdf==[200,"application/pdf","Download draft PDF"],draft_pdf
            assert catalog_saved["lines"][0]["product_id"] and catalog_saved["lines"][0]["description"]==override_name
            assert catalog_saved["total"]=="13.46" and catalog_saved["lines"][0]["price"]=="13.4600", catalog_saved
            assert catalog_saved["prices_include_vat"] is True, catalog_saved
            assert js("return !document.querySelector('#invoice-standard-vat') && !!document.querySelector('#invoice-drafts-editor .line-card input[step=\"0.0001\"]');")
            click("#invoice-view-draft-pdf")
            eventually(lambda: js("return document.querySelector('.invoice-pdf-dialog[open] iframe')?.getAttribute('src').startsWith('blob:');"))
            assert js("return !!document.querySelector('#invoice-drafts-editor') && !document.querySelector('#invoice-drafts .issued-status');")
            click(".invoice-pdf-dialog header button")
            eventually(lambda: js("return !document.querySelector('.invoice-pdf-dialog[open]');"))
            live_issue = os.environ.get("MYBIZ_LIVE_INVOICE_SMOKE") == "true"
            if live_issue:
                click("#invoice-issue")
                eventually(lambda: js("return !!document.querySelector('dialog[open] .official-rehearsal button[type=submit]');"))
                assert js("return !document.querySelector('.official-rehearsal input[type=checkbox]') && !document.querySelector('.official-rehearsal button[type=submit]').disabled;")
                click(".official-rehearsal button[type=submit]")
                eventually(lambda: js("return !!document.querySelector('dialog[open] a[download][href*=\"/booked-invoices/\"]');"))
                click("//dialog[@open]/button[normalize-space(.)='Close']", "xpath")
                eventually(lambda: js("return !!document.querySelector('.booked-invoice a[download]');"))
                assert js("const period=document.querySelector('.booked-dates dt')?.parentElement?.nextElementSibling; return period?.querySelectorAll('time').length===2 && !period.textContent.includes('[object Object]');"), "Service range must render as two actual dates"
                original_pdf=pdf_from_selected_invoice()

            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.clearDeviceMetricsOverride","params":{}})
            eventually(lambda: js("return document.documentElement.clientWidth>900;"))
            click("nav a[href='#catalog']")
            # Chrome need not make a collapsed, already-selected option clickable.
            # Wait for the visible select and only change it when necessary.
            catalog_filter = "#catalog-status-filter"
            eventually(lambda: js("return document.querySelector(arguments[0])?.getClientRects().length > 0;", catalog_filter))
            if js("return document.querySelector(arguments[0]).value !== 'all';", catalog_filter):
                type_text(catalog_filter, "\ue011")  # Home selects the first option.
            eventually(lambda: js("return document.querySelector(arguments[0])?.value === 'all';", catalog_filter))
            click("//li[@data-product-code='MOBILE-CSV']//button[normalize-space(.)='Edit']", "xpath")
            assert js("return document.querySelector('#catalog-price').value==='10.1234';")
            replace_text("#catalog-price","22.50")
            open_details("#catalog-service-options")
            eventually(lambda: js("return !!document.querySelector('#catalog-vat-rate option[value=STANDARD_22]');"))
            click("#catalog-vat-rate option[value=STANDARD_22]")
            click("#catalog-editor button[type=submit]")
            eventually(lambda: js("""return document.querySelector("li[data-product-code=MOBILE-CSV] .catalog-meta")?.textContent.includes("22.50 EUR");"""))
            click("nav a[href='#invoice-drafts']")

            def open_catalog_invoice(discard=False):
                invoice_list(discard=discard)
                click("[data-invoice-stage=ISSUED]")
                selector = f"#invoice-drafts a[data-document-id='{catalog_invoice}']"
                eventually(lambda: js("return !!document.querySelector(arguments[0]);", selector))
                js("document.querySelector(arguments[0]).scrollIntoView({block:'center',behavior:'instant'});", selector)
                click(selector)
                eventually(lambda: js("return !!document.querySelector('.booked-invoice a[download]');"))

            if live_issue:
                open_catalog_invoice()
                assert js("return !document.querySelector('#invoice-drafts-editor') && !!document.querySelector('.booked-invoice a[download]');")
                for lang in ('en','sl'):
                    click(f"#locale option[value='{lang}']")
                    assert original_pdf==pdf_from_selected_invoice(), "Archived original must not be re-rendered on language change"
                if shutil.which("pdftotext"):
                    content=subprocess.check_output(["pdftotext","-","-"],input=original_pdf).decode()
                    assert override_name in content and "13.46" in content and "22.50" not in content and "TEST" not in content, content
                click("#locale option[value='en']")
                frozen=read_invoice(catalog_invoice)
                assert frozen["official_issued"] and frozen["total"]==catalog_saved["total"] and frozen["lines"]==catalog_saved["lines"]
            click("nav a[href='#invoice-drafts']")
            new_from_catalog("22.5")
            if live_issue:
                open_catalog_invoice(discard=True)
            else:
                invoice_list(discard=True)
            call("POST",root+"/goog/cdp/execute",{"cmd":"Emulation.setDeviceMetricsOverride","params":{
                "width":390,"height":844,"deviceScaleFactor":2,"mobile":True,
            }})
            print("Browser catalog-to-invoice passed: mobile line override, desktop catalog update, frozen saved line and current new-draft price.")

            click("nav a[href='#tax-review']")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Annual FURS review';"))
            click("//section[@id='tax-review']//button[normalize-space(.)='Open filed returns archive']", "xpath")
            eventually(lambda: js("return document.activeElement?.id==='tax-filing-archive';"))
            call("POST",find("//div[@id='tax-filing-archive']/header/button[normalize-space(.)='Record a filed return']","xpath")+"/value",{"text":"\ue007"})
            type_text("#filing-ref", "EDP-BROWSER-14")
            click("#filing-link-review")
            click("#filing-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#tax-filing-archive .filing-summary h2')?.textContent==='EDP-BROWSER-14';"))
            assert js("return document.querySelector('#tax-filing-archive .filing-summary').textContent.includes('Revision 2');")
            from tax_archive_smoke import XML
            with tempfile.TemporaryDirectory() as tmp:
                receipt_path = Path(tmp) / "browser-receipt.xml"
                receipt_path.write_bytes(XML)
                type_text("#filing-file-RECEIPT", str(receipt_path))
                click("//form[.//input[@id='filing-file-RECEIPT']]/button", "xpath")
                eventually(lambda: js("return document.querySelector('#tax-filing-archive .filing-file a')?.textContent==='browser-receipt.xml';"))
            archive_file = call("POST", root+"/execute/async", {"script": """
                const done=arguments[arguments.length-1];
                fetch(document.querySelector('#tax-filing-archive .filing-file a').href)
                    .then(async r=>done([r.headers.get('content-disposition'),(await r.arrayBuffer()).byteLength]))
                    .catch(e=>done([String(e)]));
            """, "args":[]})
            assert archive_file[0].startswith('attachment;') and archive_file[1]==len(XML), archive_file
            click("#tax-filing-archive details summary")
            type_text("#filing-reason", "Synthetic archive correction")
            click("#tax-filing-archive details button[type=submit]")
            eventually(lambda: js("return document.querySelector('#tax-filing-archive .filing-summary .pill')?.textContent==='Mistaken record';"))
            assert js("return document.querySelector('#tax-filing-archive .filing-file a')?.textContent==='browser-receipt.xml';")
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#tax-filing-archive h2')?.textContent.startsWith('Arhiv oddanih obračunov');"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser tax archive passed: linked filing, XML upload/download, retained invalidation, and bilingual mobile layout")
            open_workspace("tax-calendar")
            eventually(lambda: js("return document.querySelector('#calendar-heading').innerText==='Koledar obveznosti';"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#calendar-heading').innerText==='Obligations calendar';"))
            click('#calendar-year option[value="2026"]')
            eventually(lambda: js("return document.querySelector('#calendar-year')?.value==='2026';"))
            click("//section[@id='tax-calendar']//button[normalize-space(.)='Edit profile']", "xpath")
            click("#calendar-cadence option[value=MONTHLY]")
            click("#calendar-confirm")
            click("#calendar-profile-editor button[type=submit]")
            eventually(lambda: js("return document.querySelector('#tax-calendar .feedback.success')?.textContent==='Profile saved.';"))
            click('#calendar-year option[value="2026"]')
            click('#calendar-month option[value="12"]')
            eventually(lambda: js("return document.querySelector('#tax-calendar [data-key=ADVANCE_MONTH-2026-11] .calendar-date')?.textContent.includes('21 Dec 2026');"))
            click("#tax-calendar [data-key=ADVANCE_MONTH-2026-11] button")
            eventually(lambda: js("return document.querySelector('#tax-calendar [data-key=ADVANCE_MONTH-2026-11] [data-local-mark]')?.textContent==='Marked complete';"))
            # Compare urgency filters to the full calendar's open regular rows.
            # Use Ljubljana date, as the API does, without fixing the CI run to a particular day.
            click('#calendar-month option[value=""]')
            eventually(lambda: js("return document.querySelectorAll('#tax-calendar .calendar-events li').length>6;"))
            calendar_ranges=js("""const today=new Intl.DateTimeFormat('sv-SE',{
                    timeZone:'Europe/Ljubljana'}).format(new Date());
                const max=new Date(Date.parse(today+'T00:00:00Z')+30*86400000).toISOString().slice(0,10);
                const open=[...document.querySelectorAll('#tax-calendar .calendar-events li')]
                    .filter(x=>!x.querySelector('[data-local-mark]')&&
                        x.querySelector('.calendar-event-meta').textContent.includes('Regular deadline'));
                const due=x=>x.querySelector('time').dateTime;
                return {
                    SOON:open.filter(x=>due(x)>=today&&due(x)<=max).map(x=>x.dataset.key),
                    OVERDUE:open.filter(x=>due(x)<today).map(x=>x.dataset.key)
                };""")
            for mode in ("SOON","OVERDUE"):
                click('#calendar-view option[value="'+mode+'"]')
                eventually(lambda: js("return document.querySelector('#calendar-view').value;")==mode)
                assert js("return [...document.querySelectorAll('#tax-calendar .calendar-events li')].map(x=>x.dataset.key);")==calendar_ranges[mode], mode
                assert "ADVANCE_MONTH-2026-11" not in calendar_ranges[mode]
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#calendar-view option[value=OVERDUE]')?.textContent==='Zamujeni roki';"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#calendar-view option[value=SOON]')?.textContent==='Due in the next 30 days';"))
            click('#calendar-view option[value="ALL"]')
            eventually(lambda: js("return document.querySelector('#calendar-year')?.disabled===false;"))
            click('#calendar-year option[value="2027"]')
            eventually(lambda: js("return document.querySelector('#calendar-year')?.value==='2027';"))
            click('#calendar-month option[value="3"]')
            eventually(lambda: js("return document.querySelector('#calendar-month')?.value==='3';"))
            eventually(lambda: js("return document.querySelector('#tax-calendar [data-key=FILING-2026] .calendar-date')?.textContent.includes('31 Mar 2027');"))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#calendar-heading').innerText==='Koledar obveznosti';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            print("Browser tax calendar passed: confirm profile, review adjusted due date, mark locally, filter upcoming and overdue obligations, choose annual due year, bilingual mobile layout")
            # The annual deadline is in 2027, but it opens the 2026 tax review.
            assert js("return document.querySelector('[data-key=FILING-2026] [data-open-tax-review]').textContent==='Odpri letni pregled za 2026';")
            click("nav a[href='#tax-review']")
            eventually(lambda: js("return document.querySelector('#tax-year')?.value==='2024' && !document.querySelector('#tax-review').closest('[hidden]');"))
            replace_text("#tax-revenueSource","Unsaved source must survive cancellation")
            open_workspace("tax-calendar")
            eventually(lambda: js("return !!document.querySelector('[data-key=FILING-2026] [data-open-tax-review]')?.getClientRects().length;"))
            click("[data-key=FILING-2026] [data-open-tax-review]")
            answer_confirmation(False)
            assert js("return location.hash==='#tax-calendar' && document.querySelector('#tax-revenueSource').value==='Unsaved source must survive cancellation';")
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('[data-key=FILING-2026] [data-open-tax-review]').textContent==='Open annual review for 2026';"))
            click("[data-key=FILING-2026] [data-open-tax-review]")
            answer_confirmation(True)
            eventually(lambda: js("""return location.hash==='#tax-review'
                && document.querySelector('#tax-year')?.value==='2026'
                && document.querySelector('#tax-period-start')?.value==='2026-02-01'
                && document.activeElement?.id==='tax-heading';"""))
            click("#locale option[value='sl']")
            eventually(lambda: js("return document.querySelector('#tax-heading').innerText==='Letni obračun FURS';"))
            print("Browser DDD calendar link passed: exact tax year, protected unsaved edits, bilingual label and focus")
            def partner_records(who):
                open_workspace("partners")
                eventually(lambda: js("return document.querySelector('#partners-workspace')?.closest('[hidden]')===null;"))
                click(f"[data-partner-id='{linked[who]}'] [data-partner-action=activity]")
                eventually(lambda: js("return document.querySelector('#partner-activity-heading')?.textContent==='Povezani zapisi';"))

            def link_record(kind,item,route):
                click(f"#partner-activity-kind option[value={kind}]")
                selector=f"#partner-activity [data-partner-record='{linked[item]}'] a"
                for browser_page in range(10):
                    eventually(lambda: js("return document.querySelector('#partner-activity').getAttribute('aria-busy')==='false';"))
                    if js("return !!document.querySelector("+json.dumps(selector)+");"):
                        click(selector)
                        break
                    next_label="Naslednja stran"
                    assert js("""return [...document.querySelectorAll('#partner-activity button')]
                        .some(b=>b.textContent.trim()==='Naslednja stran'&&!b.disabled);"""),(kind,item,browser_page)
                    click(f"//section[@id='partner-activity']//button[normalize-space(.)='{next_label}']","xpath")
                    eventually(lambda: js(f"return document.querySelector('#partner-activity .catalog-tabs span')?.textContent==='Stran {browser_page+2}';"))
                else:
                    raise AssertionError(f"Linked record {item} wasn't found within the pagination limit")
                eventually(lambda: js("return location.hash==="+json.dumps("#"+route+"/"+linked[item])+";"))

            partner_records("buyer")
            link_record("INVOICE","invoice","invoice-drafts")
            eventually(lambda: js("return !!document.querySelector("+json.dumps("#invoice-drafts [data-document-id='"+linked["invoice"]+"'][aria-pressed=true]")+");"))
            eventually(lambda: js("return [...document.querySelectorAll('#invoice-drafts-service option')].some(o=>o.textContent.includes('Čas za storitev'));"))
            open_details("#invoice-drafts .document-notes")
            type_text("#invoice-drafts .document-notes textarea"," Unsaved route check")
            open_workspace("partners")
            click("nav a[href='#invoice-drafts']")
            eventually(lambda: js("return document.querySelector('#invoice-drafts .document-notes textarea')?.value.includes('Unsaved route check');"))

            for kind,item,route in (("QUOTE","quote","quotes"),("CONTRACT","contract","contracts")):
                partner_records("buyer")
                link_record(kind,item,route)
                selector="#"+route+" [data-document-id='"+linked[item]+"'][aria-pressed=true]"
                eventually(lambda: js("return !!document.querySelector("+json.dumps(selector)+");"))
            partner_records("buyer")
            link_record("RECEIPT","receipt","finance")
            eventually(lambda: js("return document.querySelector('#finance-linked-receipt')?.dataset.receiptId==="+json.dumps(linked["receipt"])+";"))
            partner_records("supplier")
            eventually(lambda: js("return document.querySelector('#partner-activity [role=status]')?.textContent.includes('še ni povezanih');"))
            click("#locale option[value='en']")
            eventually(lambda: js("return document.querySelector('#partner-activity-heading')?.textContent==='Linked records';"))
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            link_record("EXPENSE","expense","expenses")
            eventually(lambda: js("return document.querySelector('#expenses .expense-detail')?.textContent.includes('SUP-011');"))
            assert js("return document.querySelector('#expenses .expense-detail').textContent.includes('Archived');")
            print("Browser partner links passed: exact invoice, quote, contract, receipt and archived expense on 390px plus refreshed catalog")
            if live_issue:
                # The actual issued, unpaid invoice must become evidence, not just
                # an amount in the separate annual business overview.
                current = js("return new Intl.DateTimeFormat('en',{timeZone:'Europe/Ljubljana',year:'numeric'}).format(new Date());")
                click("nav a[href='#tax-review']")
                eventually(lambda: js("return !!document.querySelector('#tax-year');"))
                replace_text("#tax-year", current)
                click("#tax-review .report-controls button")
                eventually(lambda: js("return document.querySelector('#tax-period-end')?.value===arguments[0]+'-12-31';", current))
                tax_state = call("POST",root+"/execute/async",{"script":"""
                    const [year,done]=arguments;
                    (async()=>{
                        const me=await (await fetch('/api/v1/auth/me')).json();
                        const url='/api/v1/organizations/'+me.organizations[0].id+'/tax/annual-review/'+year;
                        const [review,suggestion]=await Promise.all([fetch(url).then(r=>r.json()),
                            fetch(url+'/revenue-suggestion?from='+year+'-01-01&through='+year+'-12-31').then(r=>r.json())]);
                        done([review.revision,suggestion.rows]);
                    })().catch(error=>done([String(error),[]]));
                ""","args":[current]})
                assert any(row["id"]==catalog_invoice and row["amount"]=="13.46" for row in tax_state[1]), tax_state
                if tax_state[0]==0:
                    total = str(sum(int(row["amount"].replace(".","")) for row in tax_state[1]))
                    total = total.zfill(3)
                    assert js("return document.querySelector('#tax-accountingRevenue')?.value===arguments[0] && [...document.querySelectorAll('#revenue-evidence [data-evidence=ISSUED_INVOICE]')].some(item=>item.textContent.includes('13.46'));", total[:-2]+"."+total[-2:])
                if tax_state[0]==0 and 1<len(tax_state[1])<=120:
                    # Removing a document flags it beside the one-click import.
                    # Re-checking the unchanged set must not add another row.
                    row='#revenue-evidence [data-revenue-document="'+catalog_invoice+'"]'
                    click(row+' button')
                    eventually(lambda: js("return document.querySelector('#tax-missing-documents')?.textContent.endsWith(': 1');"))
                    click("#tax-import-invoices")
                    eventually(lambda: js("return !!document.querySelector(arguments[0]) && !document.querySelector('#tax-missing-documents');",row))
                    click("#tax-import-invoices")
                    eventually(lambda: js("return document.querySelector('#tax-review .feedback.success')?.textContent.includes('already included');"))
                    assert js("return [...document.querySelectorAll(arguments[0])].length===1 && !document.querySelector('dialog[open]');",row)
                print("Browser FURS verified: real unpaid invoice available as revenue evidence and prefilled for a new review.")
                js("location.hash='#booked-invoice/'+arguments[0];",catalog_invoice)
                eventually(lambda: js("return document.querySelector('#invoice-payment-confirm')?.getClientRects().length > 0;"))
                assert js("return !document.querySelector('.booked-payment-form') && !!document.querySelector('#invoice-payment-edit');")
                click("#invoice-payment-edit")
                eventually(lambda: js("return document.querySelector('#invoice-payment-amount')?.value==='13.46' && !!document.querySelector('.booked-payment-form input[type=date]').value;"))
                assert js("return document.querySelector('[data-invoice-payment-status]').innerText.includes('Unpaid');")
                replace_text("#invoice-payment-amount", "3.46")
                click(".booked-payment-form button[type=submit]")
                eventually(lambda: js("return document.querySelector('[data-invoice-payment-status]')?.innerText.includes('Partially paid') && document.querySelector('[data-invoice-payment-status]')?.innerText.includes('10.00') && !document.querySelector('.booked-payment-form');"))
                click("#invoice-payment-confirm")
                eventually(lambda: js("""return document.querySelector("[data-invoice-payment-status]")?.innerText.trim()==="Paid" && !!document.querySelector('.booked-payment [role=status] a[href^="#finance/"]');"""))
                assert js("return !document.querySelector('.booked-payment-form, #invoice-payment-confirm, #invoice-payment-edit, dialog[open]');")
                print("Browser payment: editable prefills, partial payment, no-dialog full settlement and a receipt link.")

            click("nav a[href='#tax-review']")
            eventually(lambda: js("return !!document.querySelector('#tax-year');"))
            replace_text("#tax-year","2031")
            click("#tax-review .report-controls button")
            eventually(lambda: js("return document.querySelector('#tax-period-end')?.value==='2031-12-31';"))
            assert js("""return document.querySelector('#tax-disclosure-choice').value==='NONE'
                && !document.querySelector('#tax-disclosure-optional-note').open
                && !document.querySelector('#tax-disclosure-add');""")
            click("#tax-regime option[value=NORMIRANI]")
            click("#tax-insurance option[value=PART_TIME]")
            for key,value in (('accountingRevenue','0'),('revenueSource','Synthetic records'),
                              ('advancesAssessed','0')):
                type_text("#tax-"+key,value)
            click("#tax-inputs button[value=draft]")
            eventually(lambda: js("return document.querySelector('#tax-review .feedback.success')?.textContent==='Draft saved.';"))
            assert js("return document.querySelector('#tax-inputs button[value=reviewed]').disabled;")
            eventually(lambda: js("return !document.querySelector('#tax-confirm').matches(':disabled');"))
            click("#tax-confirm")
            eventually(lambda: js("return document.querySelector('#tax-confirm').checked && !document.querySelector('#tax-inputs button[value=reviewed]').matches(':disabled');"))
            click("#tax-inputs button[value=reviewed]")
            eventually(lambda: js("return document.querySelector('#tax-inputs [data-tax-status]')?.textContent==='Inputs reviewed';"))
            audit=call("POST",root+"/execute/async",{"script":"""
                const done=arguments[0];
                (async()=>{
                    const me=await (await fetch('/api/v1/auth/me')).json();
                    const url='/api/v1/organizations/'+me.organizations[0].id+'/tax/annual-review/2031';
                    const [saved,review]=await Promise.all([fetch(url+'?revision=1').then(r=>r.json()),fetch(url).then(r=>r.json())]);
                    done([saved.status,saved.inputs.disclosure,review.status,review.inputs.disclosure,review.filingAvailable,
                          review.inputs.advancesAssessed,review.inputs.advancesPaid,review.inputs.contributionsRecorded,review.inputs.reconciliationSource]);
                })().catch(error=>done([String(error)]));
            ""","args":[]})
            assert audit==["DRAFT",{"choice":"NONE","source":"","entries":[]},"INPUTS_REVIEWED",
                           {"choice":"NONE","source":"User declaration at annual review","entries":[]},False,"0.00",None,None,""],audit
            print("Browser Annex 16 default verified: No suggested, draft not attested, final review records declaration without notes.")



        finally:
            try:
                if session:
                    call("DELETE", "/session/" + session)
            finally:
                process.terminate()
