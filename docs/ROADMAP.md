# Roadmap

1. Foundation: repository, dependency selection, backend/frontend skeleton, Compose and CI.
2. Identity and organization settings, authorization, TOTP.
3. Catalog (editable categories, units, prices) and partners.
4. Invoicing, quotes, credit notes, PDF, UPN QR and SMTP.
5. Contracts and recurring drafts.
6. Finance, payments, expenses, fixed assets and archive.
7. Verified tax engine and obligation calendar.
8. DDD-DDD XML and official test import.
9. Dashboard, reports, exports.
10. Security, backup/restore, production acceptance.
Later: e-SLOG, bank import, VAT/foreign workflows, OCR, optional integrations.

4 December 2026 priority: advance DDD-DDD before credit notes; keep credit notes in scope.

Each phase requires tests and documented acceptance. Initial business date is a target, not a delivery guarantee.

## Implementation checkpoint (2026-12-03)

- Working development foundation: owner login, organization profile, partner and catalog editors, bilingual invoice drafts.
- Working in the development sandbox: test-only issue flow, separate numbering, retry safety, frozen snapshots and bilingual TEST PDF. Production invoice issue, delivery and tax outputs remain off.
- The bilingual final review and stale-review protection were verified in [development CI](https://github.com/KovacDamjan/mybiz/actions/runs/47051962024). [The explicit confirmation rehearsal](https://github.com/KovacDamjan/mybiz/actions/runs/47054145551) stays separate from live issuance.
- Next: continue linked corrections and delivery tracking without enabling live invoice issuance. Quote drafts and conversion to invoice drafts are separate from issuing. Keep the final NAS installation single-owner and validate separately with synthetic data.

- Sales UI: dedicated navigation, compact editable line cards, a live summary, clearer actions, and a matching quote PDF layout. Development screenshots use fictional data only.

- Linked credit-note drafts use the original invoice’s locked amounts and quantities. TEST and official sources stay separate. No credits are issued or posted.

- Recurring contracts now generate versioned, linked invoice drafts only. Continue finance and document workflows, wider UX checks and the single-install release gates.

- Finance now records incoming EUR transfers, partial/multi-invoice allocations, overdue and open balances, and reversible corrections to receipt entries. Incoming EUR supplier expenses now support editable categories, filtering, local attachments and archiving. Fixed assets now track acquisitions, increases, linked documents, disposal and retained history. Annual business reporting now separates issued amounts, received payments and recorded expenses by their own dates, with localized CSV. Continue verified tax-year recognition and the separate annual FURS workflow.

- The separate FURS workspace now stores working DDD-DDD inputs and sources with a year-specific review and version history. It does not import business dashboard totals, calculate tax, generate XML or submit a return. Next: review evidence and dates, schema mapping and verified rules, without enabling draft export early.

- The FURS archive stores already-filed returns and original XML digital receipts with year, filing reference, optional review revision, correction links and retained invalidation history. The app does not open XML, verify signatures or contact eDavki.

- An obligations calendar now covers regular startup, annual, contribution and confirmed advance instalment dates. It starts with the actual PRS date, distinguishes informational and conditional items, and records completion only locally. The bilingual worklist can narrow to upcoming or overdue open regular obligations without enabling notification delivery. The DDD-DDD calendar row opens the appropriate tax year in MyBiz and protects unsaved edits; no portal interaction.

- Annual FURS review can now reconcile selected immutable booked invoices and sourced external changes against the explicitly confirmed accounting revenue. It retains the evidence revision and rejects a repeated invoice in a second reviewed year. No statutory computation or filing is enabled.

- A PostgreSQL 17 backup and isolated restore rehearsal now compares schema, key business records and attachment checksums; corrupted bundles are rejected. The single-stack Synology/Portainer and manual recovery runbooks are prepared. Real NAS recovery and rollout are not yet approved or tested.

- Owner two-step sign-in supports standard TOTP, encrypted enrollment, one-time recovery codes, a limited attempt window and whole-account session revocation. Keep the setup key separately from database backups; the NAS remains untouched.

- Sign-in limits now cover the first factor as well as TOTP, with finite process-local state, fixed cooldown and recovery. HTTPS secure-cookie handling was exercised with a local synthetic TLS endpoint; production DSM proxy verification remains a post-install owner check.

- UPN QR now has an [internal encoder and vector PDF proof](UPN_QR.md), with exact byte, checksum, invalid-input and PDF decoding tests. Booking integration, final invoice placement and bank-reader acceptance are still required; no payment code appears on downloadable documents.

- Annual FURS review can now record explicit no-income evidence or individually sourced A/B/C rows for the local Annex 16 working review, with exact subtotals and earlier revisions unchanged. No tax calculation or filing export is enabled.

- The service catalog now has [CSV import and export](CATALOG_CSV.md) with a checked preview, bounded exact data, and all-or-none inserts. Existing service codes are never overwritten.

- Catalog actions now [duplicate to an unsaved copy and show exact price history](CATALOG_HISTORY.md), with improved search and archive filtering. Catalog edits and copies do not change previously saved invoice lines.

- Partners now expose [linked invoices, quotes, contracts, payments and supplier invoices](PARTNER_RECORDS.md). The panel retains archive and TEST distinctions and does not issue, send or pay anything.

- TEST invoices support an [append-only manual delivery record](INVOICE_DELIVERY.md), including acknowledged receipt and a reasoned correction. Booked rehearsal is separately gated; no messages are sent.

- The [SMTP rehearsal](SMTP_REHEARSAL.md) verifies the authenticated TEST PDF as an exact bilingual attachment in an in-memory loopback sink. Rejection and ambiguous timeout do not trigger retries. No mail client or send path is enabled in the application.

- [Company branding](DOCUMENT_BRANDING.md) adds an optional normalized PNG/JPEG logo to saved quote, TEST invoice and booked sample PDFs. Old documents retain their captured logo after replacement or removal. [Branding checks](../scripts/branding_smoke.py) cover scoped upload, bilingual browser use, PDF rendering and restore evidence. Next: linked credit-note confirmation and a rollback-only posting rehearsal; no live invoice or credit-note issuance.

- [Combined credit review](CREDIT_NOTE_DRAFTS.md) checks several saved drafts
  on the same invoice without posting. It apportions cumulative exact cents
  and checks the cap per original line using the selected saved versions.
  Next: transactional posted-history safeguards and a reversible test fixture
  before enabling any real credit-note operation.

- The [credit posting rehearsal](CREDIT_NOTE_DRAFTS.md#posting-rehearsal)
  proves lock contention, stale review rejection, idempotency and cumulative
  amounts in disposable PostgreSQL. There is still no production posting
  path, balance or tax adjustment. Continue the other open user
  workflows while the statutory and reconciliation release gates remain
  separate.

- [Copy to a new invoice draft](INVOICE_DRAFTS.md#copy-to-a-new-draft)
  carries independent editable lines and exact saved prices from a saved
  or TEST invoice. It requires a deliberate save and never copies issue
  status, document numbers, notes or a previously completed service date.
- Verified the official 2026 DDD-DDD v11 wire shape and its pinned EDP dependency offline using invented data with no submit capability. The local form-to-XSD crosswalk and negative cases are in [annual FURS reporting](ANNUAL_FURS.md). Effective-year business rules, rounding, official import and output stay gated.
- The disposable credit/receipt rehearsal now verifies both real PostgreSQL lock orders: a receipt invalidates the shown credit review, or a credit reduces the waiting receipt allocation cap. Existing cash and original snapshots remain immutable. No application write path changed.

- The test-only [bilingual credit PDF](CREDIT_NOTE_DRAFTS.md#credit-note-pdf-rehearsal) ties a synthetic correction to immutable booked data, rejects mismatches and shows the original reference on every page. Real credit document and posting are still disabled.

- In a disposable PostgreSQL transaction, the synthetic credit posting now commits with both marked PDF bytes or rolls back entirely. The archived original is immutable, and exact retries retrieve the already stored pair. No application write path changed.

- Part VI business mismatch checks are now exercised by a test-only, exact-cent
  fixture for the narrow regular 2026 case. Assessment is period-bound and
  independent of cash paid, offsetting adjustments remain unsupported, and
  fractional-cent results block the check rather than guessing legal rounding.
  This is not a DDD-DDD builder or exporter. See [FURS reporting](ANNUAL_FURS.md).

- The [credit sample restore](CREDIT_NOTE_DRAFTS.md#isolated-credit-pdf-restore-rehearsal)
  reproduces both marked bilingual credit pairs and their archived original
  in a separate PostgreSQL database, with exact bytes and snapshot hashes.
  Records remain immutable; this is not a production posting or restore.

- The [internal booking and SAMPLE archive transaction](INVOICE_DRAFTS.md#booking-and-sample-archive-transaction-rehearsal)
  now fails atomically on the second PDF render or storage operation. An
  exact retry neither renumbers nor rerenders. The joined path is test-only
  and does not enable issuance.

- Partner history links an already booked invoice to a separate read-only
  detail. Desktop and mobile show dates, parties, lines and totals from the
  immutable record, not today's editable profiles. This is not a legal PDF,
  nor an issuance, sending or payment action.

- The [internal annual overview](ANNUAL_OVERVIEW.md) can download a bilingual,
  formula-free Excel workbook in addition to CSV. Ordinary values are
  numeric, and exact decimal text preserves cents above Excel's precision
  limit. The export is not a DDD-DDD return. A separate internal invoicing target can be saved and compared against booked invoices by year without changing the report or tax inputs.

- The [Portainer rollback rehearsal](BACKUP_RESTORE.md#portainer-rollback-check-disposable-docker-only)
  injects a candidate startup failure after a synthetic database change,
  restores a matching snapshot into an empty volume, and requires the
  pinned images, HTTPS sign-in and exact draft to work after recovery.
  No real migration or NAS rollback is performed.

- The annual FURS evidence review now records increases and decreases
  independently and flags disagreement with any older net memo. Blank
  and explicit zero differ; previous revisions are never split or
  rewritten. This does not calculate liability or enable filing.

- The [booked SAMPLE archive guard](INVOICE_DRAFTS.md#booking-and-sample-archive-transaction-rehearsal)
  rejects half-pairs and a mismatched source digest. Restore verification
  rejects missing guards and already-loaded inconsistent pairs. It does not
  enable legal issuance or delivery.

- The 2026 FURS workspace now shows a read-only reference to four Part VI fields, without tax calculation, export or filing.

- The FURS review accepts only a four-digit year. Invalid input or a cancelled
  year change leaves the open draft and history in place; the form explains
  invalid input in both languages and keeps focus on the year field.

- The working FURS review can record a source and period for assessed advances
  for any selected year, separately from payments. The 2027 form mapping and
  filing remain disabled.


## Checkpoint: 4 December 2026, evening

- The current [GitHub test run](https://github.com/KovacDamjan/mybiz/actions/runs/47413623714)
  passed both TEST configurations. The bilingual annual PDF is internal only.
  The home page separates current-year booked invoices, payments and costs
  from all-time outstanding receivables and their overdue portion.
- The [private pilot migration rehearsal](https://github.com/KovacDamjan/mybiz/actions/runs/47339570632)
  kept the chosen 172.26.0.0/16 and the database volume without an
  inter-container firewall workaround. The owner performs the real
  migration and checks login and restart; CI does not touch the NAS.
- Annual DDD-DDD is download-only. The bilingual review now explains why
  the selected year cannot yet be exported and distinguishes unsaved, draft,
  reviewed and historical inputs. No XML action is available yet. Release
  requires the applicable year's verified rules and format, and independent
  validation of the manual import path. Do not equate schema acceptance or
  internal reports with this gate. No portal access or integration is required
  for ongoing development.
- No live issuance, real delivery, payment or tax-file export was enabled.
  See [release acceptance](ACCEPTANCE.md) for what still needs tests.

- The [internal expense register export](INCOMING_EXPENSES.md#internal-excel-export) saves a workbook of all matching active or archived records, not just the current page. Notes, attachments, payment status and tax filing are not included.
