#!/usr/bin/env python3
"""Exercise the posting prototype in a newly created disposable PostgreSQL database."""
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
import json
from pathlib import Path
import queue
import re
import subprocess
import sys
import threading
import time
from uuid import UUID

if len(sys.argv) < 2:
    raise SystemExit("Pass a psql command targeting a newly created mybiz_credit_rehearsal database")
COMMAND = sys.argv[1:] + ["-X", "-qAt", "-v", "ON_ERROR_STOP=1"]
PREFIX = "\\set VERBOSITY verbose\nSET statement_timeout='18s';\n"
SCHEMA = "SET search_path=credit_rehearsal,pg_catalog;\n"


def invoke(sql, error=None, schema=True):
    run = subprocess.run(COMMAND, input=PREFIX + (SCHEMA if schema else "") + sql + "\n",
                         text=True, capture_output=True, timeout=25)
    if error is not None:
        assert run.returncode and f"ERROR:  {error}:" in run.stderr, (error, run.stderr, sql)
    else:
        assert not run.returncode, (run.stderr, sql)
    return run.stdout.strip()


def uuid(number):
    return str(UUID(int=number))


ORG, OTHER, OWNER, STRANGER = map(uuid, (1, 2, 3, 4))
SOURCE, OTHER_SOURCE, CENT_SOURCE, RECEIPT_FIRST, CREDIT_FIRST = map(uuid, (20, 21, 22, 23, 24))
CREDIT_AFTER_RECEIPT, CREDIT_BEFORE_RECEIPT = map(uuid, (16, 17))
A, B, EXCESS, WRONG, HALF_CENT_A, HALF_CENT_B = map(uuid, (10, 11, 12, 13, 14, 15))
KEY_A, KEY_B, KEY_EXTRA = map(uuid, (40, 41, 42))


def preview(draft, source=SOURCE, version=1, org=ORG):
    return f"project_credit('{org}','{source}','{draft}',{version})"


def review(draft, source=SOURCE, version=1, org=ORG):
    return invoke(f"SELECT fingerprint({preview(draft, source, version, org)});")


def post(draft, key, fingerprint, source=SOURCE, version=1, org=ORG, actor=OWNER):
    assert re.fullmatch(r"[a-z0-9]{1,64}", fingerprint)
    return f"SELECT rehearse_post('{org}','{source}','{draft}',{version},'{actor}','{key}','{fingerprint}');"


def allocate(source, key, amount, org=ORG, actor=OWNER):
    assert re.fullmatch(r"[0-9]+(?:[.][0-9]+)?", str(amount))
    return f"SELECT rehearse_allocate('{org}','{source}','{actor}','{key}',{amount});"


def cash(source, org=ORG):
    return invoke(f"SELECT allocated_cash('{org}','{source}');")


assert invoke("SELECT current_database();", schema=False) == "mybiz_credit_rehearsal"
fixture = Path(__file__).with_name("fixtures") / "credit-posting-rehearsal.sql"
invoke(fixture.read_text(), schema=False)
invoke(f"""
INSERT INTO organizations VALUES('{ORG}'),('{OTHER}');
INSERT INTO owners VALUES('{ORG}','{OWNER}'),('{OTHER}','{STRANGER}');
INSERT INTO invoices VALUES ('{ORG}','{SOURCE}','SYNTHETIC-01',1.55),
 ('{OTHER}','{SOURCE}','SYNTHETIC-other',1.55),('{ORG}','{OTHER_SOURCE}','SYNTHETIC-02',5),
 ('{ORG}','{CENT_SOURCE}','SYNTHETIC-03',0.01),
 ('{ORG}','{RECEIPT_FIRST}','SYNTHETIC-04',10),('{ORG}','{CREDIT_FIRST}','SYNTHETIC-05',10);
INSERT INTO invoice_lines VALUES ('{ORG}','{SOURCE}',0,2.50,1.55),('{OTHER}','{SOURCE}',0,2.50,1.55),
 ('{ORG}','{OTHER_SOURCE}',0,1.00,5.00),('{ORG}','{CENT_SOURCE}',0,2.00,0.01),
 ('{ORG}','{RECEIPT_FIRST}',0,2.00,10),('{ORG}','{CREDIT_FIRST}',0,2.00,10);
INSERT INTO drafts VALUES ('{ORG}','{A}','{SOURCE}',1,'Synthetic half A','{{"0":"1.2500"}}'),
 ('{ORG}','{B}','{SOURCE}',1,'Synthetic half B','{{"0":"1.2500"}}'),
 ('{ORG}','{EXCESS}','{SOURCE}',1,'Synthetic excess','{{"0":"0.0001"}}'),
 ('{ORG}','{WRONG}','{OTHER_SOURCE}',1,'Another original','{{"0":"1"}}'),
 ('{OTHER}','{A}','{SOURCE}',1,'Another tenant','{{"0":"1.2500"}}'),
 ('{ORG}','{HALF_CENT_A}','{CENT_SOURCE}',1,'First half cent','{{"0":"1"}}'),
 ('{ORG}','{HALF_CENT_B}','{CENT_SOURCE}',1,'Second half cent','{{"0":"1"}}'),
 ('{ORG}','{CREDIT_AFTER_RECEIPT}','{RECEIPT_FIRST}',1,'After receipt','{{"0":"1"}}'),
 ('{ORG}','{CREDIT_BEFORE_RECEIPT}','{CREDIT_FIRST}',1,'Before receipt','{{"0":"1"}}');
""")
invoke(allocate(SOURCE, uuid(60), '0.70'))
initial_a = review(A)
initial_b = review(B)
original_cash = cash(SOURCE)
assert original_cash == "0.70"
invoke(post(A, KEY_A, initial_a, actor=STRANGER), "42501")
invoke(post(A, KEY_A, initial_a, org=OTHER), "42501")
invoke(post(A, KEY_A, initial_a, version=2), "40001")
invoke(post(A, KEY_A, "0"*64), "40001")
invoke(post(A, KEY_A, "0"), "22023")
invoke(post(WRONG, KEY_A, initial_a), "40001")
assert invoke("SELECT count(*) FROM posted;") == "0"

# Sequential rehearsal proved the correct figures then rolls back every posting.
sql = f"BEGIN; {post(A,KEY_A,initial_a)} {post(A,KEY_A,initial_a)} " + f"""
SELECT rehearse_post('{ORG}','{SOURCE}','{B}',1,'{OWNER}','{KEY_B}',fingerprint({preview(B)}));
ROLLBACK;
"""
first, duplicate, last = map(lambda t: json.loads(t, parse_float=Decimal), invoke(sql).splitlines())
assert first == duplicate and first["mode"] == "REHEARSAL"
assert first["creditTotal"] == Decimal("0.78") and first["netInvoice"] == Decimal("0.77")
assert first["openReceivable"] == Decimal("0.07") and first["potentialOverpayment"] == 0
assert last["creditTotal"] == Decimal("0.77") and last["netInvoice"] == 0
assert last["openReceivable"] == 0 and last["potentialOverpayment"] == Decimal("0.70")
assert last["sourceReference"] == "SYNTHETIC-01" and last["lines"][0]["quantity"] == Decimal("1.2500")
assert invoke("SELECT count(*) FROM posted;") == "0"

# Observe an actual PostgreSQL lock wait before advancing the first transaction.
def race(first_sql, contender_sql, expected_error=None):
    holder = subprocess.Popen(COMMAND, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, text=True, bufsize=1)
    replies = queue.Queue()

    def read():
        for line in holder.stdout:
            replies.put(line.strip())

    threading.Thread(target=read, daemon=True).start()
    try:
        holder.stdin.write(PREFIX + SCHEMA + f"BEGIN; {first_sql}\nSELECT 'HOLDER_READY';\n")
        holder.stdin.flush()
        holder_result = replies.get(timeout=12)
        assert replies.get(timeout=12) == "HOLDER_READY"
        with ThreadPoolExecutor(max_workers=1) as pool:
            result = pool.submit(invoke, "SET application_name='credit_waiter';\n" + contender_sql, expected_error)
            try:
                for _ in range(60):
                    if invoke("""
                        SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                         AND application_name='credit_waiter' AND wait_event_type='Lock');
                    """) == "t":
                        break
                    if result.done():
                        raise AssertionError("The contender unexpectedly did not wait")
                    time.sleep(0.10)
                else:
                    raise AssertionError("No waiting credit transaction observed")
                holder.stdin.write("COMMIT;\n\\quit\n")
                holder.stdin.flush()
                holder.stdin.close()
                assert holder.wait(timeout=10) == 0, holder.stderr.read()
                return holder_result, result.result(timeout=22)
            finally:
                if holder.poll() is None:
                    holder.kill()
    finally:
        if holder.poll() is None:
            holder.kill()
        holder.wait(timeout=10)


# The winning synthetic posting is committed within this dedicated database only,
# so a second connection can observe and reject a stale review after it wakes.
winner, _ = race(post(A, KEY_A, initial_a), post(B, KEY_B, initial_b), "40001")
assert json.loads(winner, parse_float=Decimal)["creditTotal"] == Decimal("0.78")
assert invoke(post(A, KEY_A, initial_a)) == winner
invoke(post(B, KEY_A, initial_b), "23505")
invoke(post(A, KEY_EXTRA, review(A)), "23505")
fresh_b = review(B)
assert fresh_b != initial_b
p1, p2 = race(post(B, KEY_B, fresh_b), post(B, KEY_B, fresh_b))
assert p1 == p2 and json.loads(p2, parse_float=Decimal)["creditTotal"] == Decimal("0.77")
assert invoke("SELECT count(*),sum(amount) FROM posted;") == "2|1.55"
invoke(f"SELECT {preview(EXCESS)};", "23514")
invoke("UPDATE posted SET amount=amount;", "23514")
invoke("DELETE FROM posted;", "23514")
invoke("TRUNCATE posted, sample_credit_pairs;", "23514")
assert cash(SOURCE) == original_cash
assert invoke(f"SELECT count(*) FROM posted WHERE org='{OTHER}';") == "0"

cent_a = review(HALF_CENT_A, CENT_SOURCE)
invoke(post(HALF_CENT_A, uuid(51), cent_a, CENT_SOURCE))
invoke(f"SELECT {preview(HALF_CENT_B, CENT_SOURCE)};", "23514")
assert invoke("SELECT count(*) FROM posted;") == "3"

# A real concurrent draft edit cannot pass a previously reviewed version.
old_wrong = review(WRONG, OTHER_SOURCE)
edited, _ = race(
    f"UPDATE drafts SET version=2,reason='Edited sample' WHERE (org,id)=('{ORG}','{WRONG}') RETURNING version;",
    post(WRONG,uuid(52),old_wrong,OTHER_SOURCE), "40001")
assert edited == "2"
assert review(WRONG, OTHER_SOURCE, version=2) != old_wrong
assert invoke("SELECT count(*) FROM posted;") == "3"
# Receipt wins: cash changes while the credit waits at the shared tenant lock.
# No credit can be posted against the now-stale shown balance.
before_receipt = review(CREDIT_AFTER_RECEIPT, RECEIPT_FIRST)
allocation, _ = race(
    allocate(RECEIPT_FIRST, uuid(61), '8.00'),
    post(CREDIT_AFTER_RECEIPT, uuid(62), before_receipt, RECEIPT_FIRST), '40001')
assert allocation == '8.00' and cash(RECEIPT_FIRST) == '8.00'
after_receipt = review(CREDIT_AFTER_RECEIPT, RECEIPT_FIRST)
assert after_receipt != before_receipt
posted_after = json.loads(invoke(post(CREDIT_AFTER_RECEIPT, uuid(62), after_receipt, RECEIPT_FIRST)), parse_float=Decimal)
assert posted_after['cashAllocated'] == Decimal('8.00')
assert posted_after['potentialOverpayment'] == Decimal('3.00')
assert posted_after['openReceivable'] == 0
assert cash(RECEIPT_FIRST) == '8.00'  # no refund, reversal, or alteration of money already received
invoke(allocate(RECEIPT_FIRST, uuid(63), '0.01'), '23514')
assert invoke(allocate(RECEIPT_FIRST, uuid(61), '8.00')) == '8.00'  # harmless historical retry

# Credit wins: waiting receipt allocation must respect the reduced balance.
checked = review(CREDIT_BEFORE_RECEIPT, CREDIT_FIRST)
held, _ = race(post(CREDIT_BEFORE_RECEIPT, uuid(64), checked, CREDIT_FIRST),
               allocate(CREDIT_FIRST, uuid(65), '5.01'), '23514')
assert cash(CREDIT_FIRST) == '0.00'
assert invoke(allocate(CREDIT_FIRST, uuid(65), '5.00')) == '5.00'
assert invoke(allocate(CREDIT_FIRST, uuid(65), '5.00')) == '5.00'
invoke(allocate(CREDIT_FIRST, uuid(65), '4.99'), '23505')
invoke(allocate(CREDIT_FIRST, uuid(66), '0.01'), '23514')
invoke(allocate(SOURCE, uuid(66), '0.001'), '22023')
invoke(allocate(SOURCE, uuid(66), '0.01', actor=STRANGER), '42501')
assert invoke(post(CREDIT_BEFORE_RECEIPT, uuid(64), checked, CREDIT_FIRST)) == held
assert json.loads(held, parse_float=Decimal)['cashAllocated'] == 0  # exact original snapshot
assert cash(CREDIT_FIRST) == '5.00'
assert cash(SOURCE, OTHER) == '0.00'
assert invoke("SELECT count(*) FROM posted;") == '5'
assert invoke("SELECT count(*),sum(amount) FROM receipt_allocations;") == '3|13.70'
invoke("UPDATE receipt_allocations SET amount=amount;", '23514')
invoke("DELETE FROM receipt_allocations;", '23514')
invoke("TRUNCATE receipt_allocations;", '23514')
print("Credit and receipt-order rehearsal passed: stale review, reduced cap, unchanged cash, historical retry")
print("Credit posting rehearsal passed: real lock contention, stale and duplicate requests, exact cents, unchanged cash, append-only snapshots, rollback")
