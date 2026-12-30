# Production credit notes

For the supported domestic EUR small-business VAT-exempt invoices with an immutable
original PDF, select the original in Credit notes, enter the reason and quantities,
save, review the final credit and issue it. A credit is a separate document, numbered
in the CN-year sequence. The exact PDF and financial snapshot commit together.
No original invoice or receipt changes. A credit reduces the receivable; a possible
overpayment remains visible and is not a recorded or executed refund.
The final review uses the actual previously credited quantities and amounts, rather
than the draft estimate, and fails if a competing posting or payment changes the review.

The PDF identifies the original invoice, issue date, parties, changed quantities,
individual reductions and the total. The design is based on ZDDV-1 Arts. 81 and 83
(https://pisrs.si/pregledPredpisa?id=ZAKO4701).
Only the original small-business exemption case is supported here; registered VAT
credit notes and refund processing require further integration. Gross business
report amounts subtract issued credits by issue date; revenue evidence offers
the separately identified negative credit. Cross-period documents must be reviewed
for recognition; this is not an automatic tax determination. DDD XML remains
subject to official schema and import verification. 

## Historical design and isolated tests


Open **Dobropisi / Credit notes**, choose a booked invoice and enter a reason and the quantity to credit on each affected line. Use all quantities for a full draft. Test sources are offered only when the explicit test configuration is enabled and cannot be promoted into the official path.

The editor reads the immutable source invoice, including its buyer, issue date, reference and line amounts. For a booked source, open the original read-only detail in another tab to keep unsaved quantities and notes in place. Saving adds a separate versioned draft and never edits the invoice, allocates a number, creates a payment, changes a tax or finance balance, or sends a document. The database prevents switching the linked source. The draft is not an issued credit note.

The current draft calculation supports domestic EUR bank-transfer snapshots (the currently supported exempt status for official sources). It allocates the original document discount by differences of cumulative rounded line totals; selecting all original quantities reproduces the original amount exactly. Partial quantities within a line are prorated against that line's net maximum. Duplicate line selections, out-of-range quantities, and totals of zero are rejected. This is a calculation for a single draft, not a balance reservation; before activating issuance, reconcile cumulative posted credits with remaining quantity and amount and enforce this atomically.

The linkage is consistent with the distinction drawn by [ZDDV-1, Article 81](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) between an original invoice and a document that unambiguously amends it. This is not a compliance determination for issuing a correction. Posting, tax evidence, numbering, sending and coverage of other tax regimes remain separate release gates.

## Combined review of saved drafts

Open a saved credit draft and choose **Preveri več osnutkov / Check multiple
drafts**. Select up to ten saved drafts for the same original, in the order
you want to simulate them. The review starts from zero simulated credits.
It reads the explicit saved versions in one read-only database transaction
and rejects a stale version, duplicate selection or a different source.

For each line, the proposed amount is the difference of the rounded cumulative
entitlement before and after that selection. For example, two halves of €1.55
are €0.78 and €0.77, not €0.78 twice. Quantities are capped on each line even
when value remains on other lines. A proposed zero-value credit or a quantity
over the cap rejects the entire simulation and identifies the affected original line. Order can move a cent between
drafts, but not change the total for an accepted fixed set of quantities.

The preview does not reserve anything, edit drafts, assign numbers, post a
transaction or adjust debts or tax. It has no production ledger of prior
credits to consult and does not account for corrections made outside MyBiz.
Before enabling posting, use a locked immutable ledger, include prior posted
credits and distinguish adjustments from payments and refunds.

## Posting rehearsal

The SQL prototype and its runner live under `scripts/`, outside the
application artifact, HTTP routes, Compose deployment and Flyway migrations.
CI creates a fresh PostgreSQL database named `mybiz_credit_rehearsal`, loads
synthetic invoices there and destroys that database at the end. The runner
will not run against the application database, and CI checks that the
rehearsal schema and rows never enter it.

The prototype locks the scoped original invoice before the draft, reads
the latest posting history and requires an unchanged draft version and
review fingerprint. A competing transaction waits for the source lock,
then must use a new review if another posting was accepted. An exact retry
of the same reviewed draft returns the original immutable snapshot. The
snapshot retains the original reference, changed lines and amount. A second
draft using the remaining half of a €1.55 invoice contributes €0.77 after
the first recorded €0.78. No draft can exceed the remaining quantity on
an individual line or claim an already used cent.

One scenario rolls back the complete sequence. The concurrency scenarios
commit synthetic rows inside the disposable database only so another
session can see them after waiting on a real PostgreSQL lock. Credits
reduce the net amount owed in the projection. Existing received money
does not change: a possible overpayment is shown separately, never
treated as a refund or used to change allocations.

### Concurrent receipt-ledger rehearsal

The disposable fixture now reads already-received cash from separate,
append-only synthetic allocations, not a balance stored on the invoice.
Both rehearsal writers use the same tenant-row-first order as the
application's receipt writer, followed by the original-invoice row. The
figure is recomputed after the shared lock, without assuming that a review
shown before waiting is still current.

- A receipt recorded first makes a waiting credit review stale. With a new
  review, an amount already received above the revised invoice total stays
  visible as a possible overpayment, not a refund.
- A credit posted first lowers the available allocation limit. The waiting
  allocation above the new limit is rejected; the exact remainder is accepted.
- Exact retries return the earlier result even if the balance has since
  changed. Different data under the same key is rejected; historical rows are
  not rewritten.

These PostgreSQL lock-wait tests run only in the synthetic scratch schema.
The application receipt endpoint and its real ledger are unchanged. Multi-
invoice allocations, reversal of receipt evidence and explicit refunds still
need integrated verification before activation.

Before live issuance: validate the supported document and legal
presentation, integrate with the real immutable invoice and payments
ledger, verify refund and reconciliation behavior, and define the
applicable audit trail and approval. The prototype is not a migration or
a setting that can turn on real posting.

## Credit-note PDF rehearsal

The bilingual PDF fixture lives in the backend **test sources**, not the running
application. Each page contains the synthetic credit identifier, the original
invoice identifier and date, plus an explicit invalid-document warning. It lists
the seller and buyer from the immutable booked invoice, reason, changed lines,
quantities, the reduction per line, and the total. It has no payment instructions,
QR, issue number, actual refund or delivery. The sample identifiers cannot be
promoted to official numbering.

Before rendering, the fixture checks the organization, source, original reference
and original snapshot digest against the captured correction. It verifies the
original invoice's totals and requires that each captured amount agree with the
original net allocation and the quantity already credited. The holdback test is
cent-sensitive: after the first half of a 1.55 EUR line was credited for 0.78 EUR,
the second half must show 0.77 EUR. A separate disposable-PostgreSQL test renders
against a booked snapshot after changing the current customer and seller profiles,
and the document still shows the captured names. No live posting path is called.

The explicit original reference and changed details follow the document-design
requirements in [ZDDV-1, Articles 81 and 83](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701).
This rehearsal does **not** establish compliance or the applicable legal issue
date, numbering, retention or VAT treatment of real credit notes. Before
activating, bind the actual credit ledger and original together in the same
transaction, confirm the applicable rules and accounting impact, and verify
archival and restore of both exact issued copies.

### Transaction rehearsal for the paired samples

In the same disposable PostgreSQL database, the JDBC test reads the archived
original and renders the two marked credit PDFs from the returned immutable
synthetic posting (not reconstructed from the current invoice or draft).
Posting and writing the complete byte pair share one transaction. The database
links each archive to the exact original digest and credit snapshot digest,
generates hashes for both PDF payloads, and rejects later changes.

A rendering interruption, invalid second-language payload, wrong original hash
or wrong posting hash leave neither a posting nor a partial pair. A subsequent
retry succeeds with the original review. Once committed, an exact retry reads
the stored bytes without recalculating the document; an altered request is
rejected. The original archive is untouched. This proves an internal design in
a scratch schema, not an actual-issued-credit ledger or evidence of legal
retention. Nothing goes through the running application.


### Isolated credit PDF restore rehearsal

After the transaction test, [the restore check](../scripts/test-credit-pdf-restore.sh)
takes a custom PostgreSQL dump of the disposable credit schema. It refuses to
reuse an existing database, restores in a single transaction into a fresh
database, and compares the two synthetic credit pairs and both original
language PDFs byte-for-byte, with their persisted SHA-256 values. It also
checks both snapshot bytes and fingerprints, original and posting identity,
the two exact credit amounts, and the absence of allocated cash for the sample.
The verifier recomputes the remaining amount from the frozen original and both
postings: 0.77 EUR after the first credit and 0.00 EUR after the second. It rejects
a changed original line quantity even if both archived PDF pairs and hashes
remain unchanged. In a rollback-only probe, a new preview against the restored
ledger rejects a quantity beyond the original.
The restored rows stay immutable and the restored database cannot post even
through the scratch function. The backup and restored bytes remain confined
to the disposable run; no real records, deployable schema changes, publication,
or production restore are involved.
