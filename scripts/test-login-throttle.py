"""Integration check for temporary sign-in control, against a disposable owner."""
import http.cookiejar
import json
import os
import ssl
import time
import urllib.error
import urllib.parse
import urllib.request

base=os.environ.get("MYBIZ_TEST_URL","http://127.0.0.1:8088")
scope="/api/v1/auth/"
secure=base.startswith("https://")
user=os.environ["MYBIZ_OWNER_USERNAME"]
password=os.environ["MYBIZ_OWNER_PASSWORD"]


class Client:
    def __init__(self):
        self.jar=http.cookiejar.CookieJar()
        handlers=[urllib.request.HTTPCookieProcessor(self.jar)]
        if secure:
            handlers.append(urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=os.environ["MYBIZ_TEST_CA"])))
        self.http=urllib.request.build_opener(*handlers)

    def call(self,path,status,form=None,csrf=True):
        headers={}
        body=None
        if form is not None:
            if csrf:
                token,_=self.call("csrf",200)
                headers[token["headerName"]]=token["token"]
            body=urllib.parse.urlencode(form).encode()
            headers["Content-Type"]="application/x-www-form-urlencoded"
        request=urllib.request.Request(base+scope+path,data=body,headers=headers)
        try:
            with self.http.open(request,timeout=10) as res:
                assert res.status==status,(path,res.status,status)
                return (json.load(res) if status==200 else None),res.headers
        except urllib.error.HTTPError as error:
            assert error.code==status,(path,error.code,status)
            return None,error.headers

    def sign_in(self, expected, username=user, secret=password, csrf=True):
        return self.call("login",expected,{"username":username,"password":secret},csrf=csrf)[1]


owner=Client()
owner.sign_in(401,csrf=False)
owner.call("me",401)
for _ in range(5):
    owner.sign_in(401,secret="incorrect synthetic passphrase")
owner.call("me",401)
fresh_session=Client()
assert fresh_session.sign_in(429)["Retry-After"]=="30"
fresh_session.call("me",401)
unknown=Client()
for _ in range(5):
    unknown.sign_in(401,username="synthetic-nonexistent-username",secret="incorrect synthetic passphrase")
assert unknown.sign_in(429,username="synthetic-nonexistent-username")["Retry-After"]=="30"
# Another rejected attempt must neither create a session nor extend the cooldown.
fresh_session.sign_in(429,secret="incorrect synthetic passphrase")
time.sleep(30.2)
headers=fresh_session.sign_in(204)
assert any(c.name=="JSESSIONID" and c.secure==secure for c in fresh_session.jar)
fresh_session.call("me",200)
fresh_session.call("logout",204,form={})
fresh_session.call("me",401)
if secure:
    cookies=";".join(headers.get_all("Set-Cookie",[])).lower()
    assert "jsessionid=" in cookies and "secure" in cookies and "httponly" in cookies and "samesite=strict" in cookies
print("Password throttle passed: known/unknown outcomes, CSRF, cooldown expiry, protected session and logout.")
if secure:
    print("HTTPS integration passed: trusted local TLS connection and Secure, HttpOnly, SameSite=Strict session cookie.")
