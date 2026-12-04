"""Simulate DSM/Docker replies. Does not run any real iptables command."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
from textwrap import dedent

root = Path(__file__).resolve().parents[1]
source = (root / "deploy/synology-mybiz-firewall.sh").read_text()
with tempfile.TemporaryDirectory() as tmp:
    p = Path(tmp)
    b = p / "bin"
    b.mkdir()
    fake = p / "sys"
    for letter in "abcd":
        (fake / ("docker-" + letter * 8) / "bridge").mkdir(parents=True)
    (b / "docker").write_text("#!/usr/bin/python3\n" + dedent("""
        import os, sys
        a = sys.argv[1:]
        v = os.environ.get('TOPOLOGY', 'old')
        private = ('a', '172.24.0') if v == 'old' else ('c', '172.26.0')
        web = ('b', '172.30.252') if v == 'old' else ('d', '172.30.252')
        if a[0] == 'network':
            h, net = private if a[-1].endswith('_private') else web
            if '.Options' in a[-2]:
                print('<no value>')
            else:
                print(h * 64, 'true', 'bridge', 'wrong' if v == 'invalid' else 'my-biz')
        else:
            svc = a[-1].split('-')[-2]
            h, net = private if 'my-biz_private' in a[-2] else web
            print('my-biz', svc, h * 64, net + '.' + str(3 if svc == 'backend' else 2))
        """))
    (b / "iptables").write_text("#!/usr/bin/python3\n" + dedent("""
        import os, sys, json
        from pathlib import Path
        a = sys.argv[3:]
        state = Path(os.environ['FAKE_IPT'])
        rules = json.loads(state.read_text())
        assert a[1] == 'FORWARD_FIREWALL'
        if a[0] == '-S':
            sys.exit(0)
        rule = a[2:] if a[0] != '-I' else a[3:]
        assert rule[-4:] == ['--comment', 'mybiz-pilot-managed', '-j', 'RETURN']
        assert rule[0::2][:4] == ['-i', '-o', '-s', '-d']
        assert rule[1] == rule[3] and all(x.endswith('/32') for x in [rule[5], rule[7]])
        if a[0] == '-C':
            sys.exit(0 if rule in rules else 1)
        if a[0] == '-I':
            rules.insert(0, rule)
        if a[0] == '-D':
            rules.remove(rule)
        state.write_text(json.dumps(rules))
        """))
    (b / "id").write_text("#!/bin/sh\necho 0\n")
    for f in b.iterdir():
        f.chmod(0o700)
    script = p / "script"
    script.write_text(source.replace("PATH=/usr/local/bin", "PATH=" + str(b) + ":/usr/local/bin")
        .replace("/sys/class/net/", str(fake) + "/").replace("/var/run/mybiz-synology-firewall", str(p / "state")))
    rules = p / "rules"
    untouched = [["ORIGINAL", "DROP"]]
    rules.write_text(json.dumps(untouched))

    def run(mode, topology="old", code=0):
        r = subprocess.run(["sh", str(script), mode],
            env={**os.environ, "FAKE_IPT": str(rules), "TOPOLOGY": topology}, capture_output=True, text=True)
        assert r.returncode == code, (mode, topology, r.stdout, r.stderr)
        return json.loads(rules.read_text())

    assert run("--check") == untouched
    first = run("--apply")
    assert len(first) == 5 and first[-1:] == untouched
    assert run("--apply") == first
    assert run("--apply", "invalid", 1) == first
    new = run("--apply", "new")
    assert len(new) == 5 and new != first and not any("docker-aaaaaaaa" in r for r in new)
    rules.write_text(json.dumps(untouched))
    assert run("--apply", "new") == new
    assert run("--remove", "new") == untouched
    assert run("--remove", "new") == untouched
    print("DSM simulation passed: read-only discovery, no duplicates, invalid labels rejected, bridge recreation, firewall reload and exact rollback.")
