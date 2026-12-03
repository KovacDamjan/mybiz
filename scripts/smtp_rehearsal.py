"""CI-only loopback SMTP rehearsal; no credentials, relay or configurable remote host."""
import email
from email import policy
from pathlib import Path
import os
import smtplib
import socket
import subprocess
import tempfile
import threading
from contextlib import contextmanager
from unittest.mock import patch
from uuid import UUID

SENDER="mybiz-rehearsal@sender.invalid"
RECIPIENT="mybiz-rehearsal@recipient.invalid"
HOST="127.0.0.1"
LIMIT=12*1024*1024
ATTEMPT=UUID("c2ddeb10-59ea-4316-82cf-3fce55d3b8f1")


class Capture:
    def __init__(self, server, behavior):
        self.server=server
        self.behavior=behavior
        self.commands=[]
        self.messages=[]
        self.connections=0
        self.error=None
        self.cancel=threading.Event()

    def run(self):
        try:
            self.server.settimeout(4)
            conn,_=self.server.accept()
            self.connections+=1
            with conn,conn.makefile("rb") as lines:
                conn.settimeout(4)
                def reply(data):
                    conn.sendall(data+b"\r\n")
                reply(b"220 loopback.invalid synthetic capture")
                while True:
                    line=lines.readline(4096)
                    if not line:
                        return
                    command=line.rstrip(b"\r\n").decode("ascii").lower()
                    self.commands.append(command)
                    if command.startswith(("ehlo ","helo ")):
                        reply(b"250 loopback.invalid")
                    elif command=="mail from:<"+SENDER+">":
                        reply(b"250 sender accepted")
                    elif command=="rcpt to:<"+RECIPIENT+">":
                        reply(b"550 synthetic recipient refusal" if self.behavior=="REFUSE" else b"250 recipient accepted")
                    elif command=="data":
                        reply(b"354 end with dot")
                        content=bytearray()
                        while True:
                            chunk=lines.readline(4096)
                            if chunk==b".\r\n":
                                break
                            if not chunk or len(content)+len(chunk)>LIMIT:
                                raise AssertionError("Unexpected SMTP fixture data length")
                            if chunk.startswith(b".."):
                                chunk=chunk[1:]
                            content.extend(chunk)
                        self.messages.append(bytes(content))
                        if self.behavior=="TIMEOUT":
                            self.cancel.wait(4)
                            return
                        reply(b"250 queued into this test process only")
                    elif command=="rset":
                        reply(b"250 reset")
                    elif command=="quit":
                        reply(b"221 done")
                        return
                    else:
                        reply(b"550 unsupported test command")
        except Exception as error:
            self.error=error


@contextmanager
def local_sink(behavior):
    with socket.socket(socket.AF_INET,socket.SOCK_STREAM) as server:
        server.bind((HOST,0))
        server.listen(1)
        capture=Capture(server,behavior)
        thread=threading.Thread(target=capture.run,daemon=True)
        thread.start()
        try:
            yield server.getsockname()[1],capture
        finally:
            capture.cancel.set()
            thread.join(5)
            if thread.is_alive():
                raise AssertionError("Loopback SMTP sink did not stop")
            if capture.error:
                raise capture.error


def attempt_once(port, recipient, message, timeout=2):
    if recipient!=RECIPIENT:
        raise ValueError("Only the fixed .invalid destination is permitted")
    client=None
    try:
        # Single TCP socket, numeric loopback only; hostname is a synthetic EHLO label.
        client=smtplib.SMTP(HOST,port,local_hostname="mybiz-rehearsal.invalid",timeout=timeout)
        client.sendmail(SENDER,[recipient],message)
        return "SINK_ACCEPTED"
    except (smtplib.SMTPRecipientsRefused,smtplib.SMTPSenderRefused,smtplib.SMTPDataError):
        return "REFUSED"
    except (smtplib.SMTPServerDisconnected,TimeoutError,OSError):
        # A reply lost after DATA does not tell us whether the receiver accepted it.
        return "UNCONFIRMED"
    finally:
        if client:
            client.close()


def verify_invoice_mail_rehearsal(pdf, filename, english_pdf, english_filename):
    base=Path(__file__).resolve().parents[1]
    fixture=base/"backend/src/test/java/si/mybiz/invoices/TestInvoiceMailFixture.java"
    implementation=base/"backend/src/main/java/si/mybiz/invoices/TestInvoiceMail.java"
    java=os.environ.get("JAVA_HOME")
    jdk=lambda name: str(Path(java)/"bin"/name) if java else name
    with tempfile.TemporaryDirectory(prefix="mybiz-smtp-fixture-") as directory:
        out=Path(directory)
        subprocess.run([jdk("javac"),"-d",str(out),str(implementation),str(fixture)],check=True,timeout=20)
        def assemble(recipient,name,data):
            path=out/"fixture.pdf"
            path.write_bytes(data)
            return subprocess.run([jdk("java"),"-cp",str(out),"si.mybiz.invoices.TestInvoiceMailFixture",
                recipient,name,str(path),str(ATTEMPT)],capture_output=True,timeout=15)
        def verify_mime(raw, source, name, phrase):
            message=email.message_from_bytes(raw,policy=policy.default)
            assert message["From"]==SENDER and message["To"]==RECIPIENT
            assert message["Message-ID"]==f"<{ATTEMPT}@sender.invalid>"
            assert not message["Bcc"] and not message["Cc"] and not message["Reply-To"]
            assert phrase in str(message["Subject"]) and name[:-7] in str(message["Subject"])
            assert message.is_multipart() and not message.defects
            parts=list(message.iter_parts())
            assert len(parts)==2 and parts[0].get_content_type()=="text/plain"
            assert ("ni namenjena plačilu" in parts[0].get_content()) if name.endswith("-sl.pdf") else (
                "is not payable" in parts[0].get_content())
            assert parts[1].get_content_type()=="application/pdf" and parts[1].get_filename()==name
            assert parts[1].get_payload(decode=True)==source and not parts[1].defects

        messages=[]
        for source,name,phrase in [(pdf,filename,"Preizkus pošte"),(english_pdf,english_filename,"MyBiz mail rehearsal")]:
            result=assemble(RECIPIENT,name,source)
            assert result.returncode==0, result.stderr.decode(errors="replace")
            raw=result.stdout
            assert b"\n" not in raw.replace(b"\r\n",b"") and max(map(len,raw.split(b"\r\n")))<=78
            verify_mime(raw,source,name,phrase)
            with local_sink("ACCEPT") as (port,sink):
                assert attempt_once(port,RECIPIENT,raw)=="SINK_ACCEPTED"
            assert sink.connections==1 and sink.commands.count("data")==1 and sink.messages==[raw]
            verify_mime(sink.messages[0],source,name,phrase)
            messages.append(raw)
        assert assemble(RECIPIENT,filename,pdf).stdout==messages[0]
        for recipient,name in [("actual@example.org",filename),(RECIPIENT,filename+"\r\nBcc: other@example.org"),
                                (RECIPIENT,filename.removeprefix("TEST-"))]:
            rejected=assemble(recipient,name,pdf)
            assert rejected.returncode and not rejected.stdout
        with patch("smtplib.SMTP") as connector:
            try:
                attempt_once(1,"not-allowed@example.org",messages[0])
                raise AssertionError("Unexpected destination passed")
            except ValueError:
                connector.assert_not_called()
        with local_sink("REFUSE") as (port,sink):
            assert attempt_once(port,RECIPIENT,messages[0])=="REFUSED"
        assert sink.connections==1 and "data" not in sink.commands and not sink.messages
        with local_sink("TIMEOUT") as (port,sink):
            assert attempt_once(port,RECIPIENT,messages[0],timeout=0.4)=="UNCONFIRMED"
        assert sink.connections==1 and sink.commands.count("data")==1 and sink.messages==[messages[0]]
    print("SMTP rehearsal passed: localhost only, bilingual MIME, original PDF bytes, refusal and ambiguous timeout without retry")
