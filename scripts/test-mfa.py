"""Run only with the disposable MyBiz Compose owner and a disposable key."""
import base64
import hashlib
import hmac
import http.cookiejar
import json
import os
from pathlib import Path
import shutil
import socket
import struct
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("MYBIZ_TEST_URL", "http://127.0.0.1:8088")
USERNAME = os.environ["MYBIZ_OWNER_USERNAME"]
PASSWORD = os.environ["MYBIZ_OWNER_PASSWORD"]
ROOT = "/api/v1/auth/"
ELEMENT = "element-6066-11e4-a52e-4f735466cecf"


def safe_totp_step():
    # Keep adjacent-step assertions away from a wall-clock rollover. The API
    # fetches a CSRF token before POSTing; a previous-step code prepared just
    # before rollover would be two steps old when the server checks it.
    deadline = time.monotonic() + 6
    while True:
        now = time.time()
        step = int(now // 30)
        remaining = (step + 1) * 30 - now
        if remaining > 5:
            return step
        pause = remaining + 0.05
        if time.monotonic() + pause > deadline:
            raise AssertionError("Could not acquire a stable TOTP test window")
        time.sleep(pause)


def otp(seed, offset):
    key = base64.b32decode(seed)
    step = safe_totp_step() + offset
    raw = hmac.new(key, struct.pack(">Q", step), hashlib.sha1).digest()
    off = raw[-1] & 15
    value = struct.unpack(">I", raw[off:off+4])[0] & 0x7fffffff
    return f"{value % 1000000:06d}"


class Client:
    def __init__(self):
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def request(self, path, status, data=None, csrf=True, form=False):
        headers = {}
        if data is not None:
            if csrf:
                token = self.request("csrf", 200)
                headers[token["headerName"]] = token["token"]
            headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
            data = (urllib.parse.urlencode(data) if form else json.dumps(data)).encode()
        request = urllib.request.Request(BASE + ROOT + path, data=data, headers=headers)
        try:
            with self.http.open(request, timeout=8) as response:
                assert response.status == status, (path, response.status, status)
                if path.startswith("mfa"):
                    assert "no-store" in response.headers["Cache-Control"]
                return json.load(response) if status == 200 else None
        except urllib.error.HTTPError as error:
            assert error.code == status, (path, error.code, status)
            return None

    def sign_in(self, status, code="", password=PASSWORD):
        self.request("login",status,{"username":USERNAME,"password":password,"secondFactor":code},form=True)


def api():
    client, stale, next_user = Client(), Client(), Client()
    client.sign_in(204)
    stale.sign_in(204)
    status=client.request("mfa",200)
    assert not status["enabled"] and "secret" not in status and "qrPngBase64" not in status
    client.request("mfa/enroll",403,{"password":PASSWORD},csrf=False)
    client.request("mfa/enroll",401,{"password":"wrong password"})
    enrollment=client.request("mfa/enroll",200,{"password":PASSWORD})
    assert base64.b64decode(enrollment["qrPngBase64"],validate=True).startswith(b"\x89PNG\r\n\x1a\n")
    client.request("mfa/enable",401,{"id":enrollment["id"],"code":"invalid"})
    used=otp(enrollment["secret"],-1)
    recovery=client.request("mfa/enable",200,{"id":enrollment["id"],"code":used})["codes"]
    assert len(set(recovery))==10
    client.request("me",401)
    stale.request("me",401)
    next_user.sign_in(401,password="wrong password")
    next_user.sign_in(428)
    next_user.request("me",401)
    next_user.sign_in(401,used)
    next_user.request("me",401)
    valid=otp(enrollment["secret"],1)
    next_user.sign_in(204,valid)
    next_user.request("me",200)
    fresh=Client()
    fresh.sign_in(401,valid)
    fresh.sign_in(204,recovery[0])
    assert fresh.request("mfa",200)["recoveryRemaining"]==9
    Client().sign_in(401,recovery[0])
    fresh.request("mfa/disable",401,{"password":PASSWORD,"code":recovery[0]})
    fresh.request("mfa/disable",204,{"password":PASSWORD,"code":recovery[1]})
    fresh.request("me",401)
    next_user.request("me",401)
    again=Client()
    again.sign_in(204)
    assert not again.request("mfa",200)["enabled"]

    # Finish on a disposable account with an active lock, without waiting to
    # simulate its expiration. Unit tests cover the TOTP validation window.
    enroll=again.request("mfa/enroll",200,{"password":PASSWORD})
    available=again.request("mfa/enable",200,{"id":enroll["id"],"code":otp(enroll["secret"],-1)})["codes"]
    blocked=Client()
    for _ in range(5):
        blocked.sign_in(401,"not-a-valid-code")
    blocked.sign_in(401,available[0])
    blocked.request("me",401)
    print("MFA API passed: password gate, session revocation, replay and attempt guards, one-time recovery, disable and re-login.")


def browser():
    driver=shutil.which("chromedriver") or str(Path(os.environ["CHROMEWEBDRIVER"]) / "chromedriver")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        port=sock.getsockname()[1]
    origin=f"http://127.0.0.1:{port}"

    def call(method,path,body=None, retry=False):
        req=urllib.request.Request(origin+path,method=method,headers={"Content-Type":"application/json"},
            data=None if body is None else json.dumps(body).encode())
        try:
            with urllib.request.urlopen(req,timeout=60 if path=="/session" else 15) as result:
                return json.load(result)["value"]
        except urllib.error.HTTPError as err:
            value=json.load(err).get("value",{})
            if retry and value.get("error") in ("no such element","stale element reference"):
                return None
            # Do not echo WebDriver arguments or page values containing recovery material.
            raise AssertionError(f"WebDriver {method} {path}: {value.get('error')}") from err

    def wait(check):
        for _ in range(100):
            value=check()
            if value:
                return value
            time.sleep(.1)
        raise AssertionError("MFA browser state did not become ready")

    def ready():
        try:
            return call("GET","/status").get("ready")
        except urllib.error.URLError:
            return False

    with subprocess.Popen([driver,f"--port={port}"],stdout=subprocess.DEVNULL) as process:
        session=None
        try:
            wait(ready)
            args=["--headless","--no-sandbox","--disable-dev-shm-usage","--disable-background-networking"]
            config={"args":args}
            if os.environ.get("MYBIZ_CHROME_BINARY"):
                config["binary"]=os.environ["MYBIZ_CHROME_BINARY"]
            session=call("POST","/session",{"capabilities":{"alwaysMatch":{"browserName":"chrome","goog:chromeOptions":config}}})["sessionId"]
            root="/session/"+session

            def js(script):
                return call("POST",root+"/execute/sync",{"script":script,"args":[]})

            def find(selector):
                def locate():
                    return call("POST",root+"/element",{"using":"css selector","value":selector},retry=True)
                return root+"/element/"+wait(locate)[ELEMENT]

            def click(selector):
                call("POST",find(selector)+"/click",{})

            def type_text(selector,value):
                call("POST",find(selector)+"/value",{"text":value})

            call("POST",root+"/window/rect",{"width":390,"height":920})
            call("POST",root+"/url",{"url":BASE+"#account-security"})
            click("#locale option[value=en]")
            type_text("#username",USERNAME)
            type_text("#password",PASSWORD)
            click(".login-form button[type=submit],.login-form button:not([type])")
            wait(lambda: js("return document.querySelector('#mfa-enroll-password')!==null"))
            type_text("#mfa-enroll-password",PASSWORD)
            click("#mfa-start button[type=submit]")
            wait(lambda: js("const q=document.querySelector('#mfa-setup-qr'); return q?.complete && q.naturalWidth===240 && q.alt==='MyBiz two-step sign-in setup QR code';"))
            assert js("return !document.querySelector('#mfa-enable details').open;")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            click("#mfa-enable button[type=button]")
            wait(lambda: js("return !document.querySelector('#mfa-setup-qr') && !!document.querySelector('#mfa-start');"))
            type_text("#mfa-enroll-password",PASSWORD)
            click("#mfa-start button[type=submit]")
            wait(lambda: js("const q=document.querySelector('#mfa-setup-qr'); return q?.complete && q.naturalWidth===240;"))
            click("#mfa-enable summary")
            seed=wait(lambda: js("return document.querySelector('#mfa-secret')?.value"))
            # Use the current step for this UI smoke; the API tests exercise adjacent steps.
            type_text("#mfa-confirm-code",otp(seed,0))
            click("#mfa-enable button[type=submit]")
            codes=wait(lambda: js("return document.querySelectorAll('.mfa-codes code').length===10 && [...document.querySelectorAll('.mfa-codes code')].map(e=>e.textContent)"))
            assert js("return !document.querySelector('#mfa-setup-qr') && !document.querySelector('#mfa-secret');")
            click("#account-security .mfa-card > button")
            type_text("#password",PASSWORD)
            click(".login-form button")
            wait(lambda: js("return document.querySelector('#second-factor')!==null"))
            type_text("#second-factor",codes[0])
            click(".login-form button")
            wait(lambda: js("return document.querySelector('#mfa-disable')!==null"))
            click("#locale option[value=sl]")
            assert js("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")
            assert js("return document.querySelector('#account-security-heading').textContent==='Varnost računa';")
            type_text("#mfa-disable input[type=password]",PASSWORD)
            type_text("#mfa-disable input[autocomplete=one-time-code]",codes[1])
            click("#mfa-disable button[type=submit]")
            wait(lambda: js("return document.querySelector('#mybiz-confirmation[open] h2')?.textContent==='Izklop dvostopenjske prijave';"))
            assert js("return document.activeElement?.hasAttribute('data-confirm-cancel');")
            click("#mybiz-confirmation [data-confirm-accept]")
            wait(lambda: js("return !!document.querySelector('#account-security .mfa-card > button');"))
            print("MFA browser passed: local QR, cancel, manual fallback, enrollment, recovery-code sign-in, localized mobile view, and disable.")
        finally:
            try:
                if session:
                    call("DELETE","/session/"+session)
            finally:
                process.terminate()


if os.environ.get("MYBIZ_TEST_BROWSER")=="true":
    browser()
api()
