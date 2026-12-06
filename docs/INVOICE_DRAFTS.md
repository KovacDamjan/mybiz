# Invoice drafts

Drafts are for domestic Slovenian customer profiles and EUR only. Owners can create and edit them; organization members can read them. New drafts take the invoice date from Europe/Ljubljana and suggest the due date from the customer's payment terms. Manual lines and catalog lines can be edited, removed and reordered. Catalog selection copies the description, price, unit and discount; a line edit does not write back to the catalog. Existing drafts keep those values when catalog values change. Two browser tabs cannot silently overwrite the same saved version.

The server rounds each discounted line to two decimals (half up), sums the rounded amounts and rounds after the optional document discount. The preview uses the same calculation with integer arithmetic. Drafts have no invoice number. Issuance, tax treatment, PDF, UPN QR and delivery remain disabled pending implementation and compliance review.

CI runs the Java rounding tests during the backend image build and an authenticated smoke test through the Compose reverse proxy. The smoke test uses synthetic disposable records and checks CSRF, stored totals, line reordering, stale-write rejection and organization access.

## Test issuance

Set `MYBIZ_TEST_ISSUANCE=true` on a disposable development deployment to expose the bilingual test issue button. It is off by default. There is no production issuance endpoint or switch, no PDF or tax clause is generated, and test numbers are clearly labeled `TEST-<year>-<sequence>`. Business dates use Europe/Ljubljana. Never use real customer data for test issuance.

Issuing locks the draft in the same transaction that allocates its organization/year sequence number and stores a snapshot of the parties, lines and totals. Retries for the same draft return its original result; stale versions are rejected on the first attempt. Test-issued drafts no longer accept edits and snapshot rows reject changes or deletion. These records are for development verification, not production receivables or official invoices.

For the future production profile, verify requirements against the effective [ZDDV-1, in particular Articles 81–83 and 94](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) and the [VAT implementing regulation](https://pisrs.si/pregledPredpisa?id=PRAV7542) before enabling real numbers, clauses or delivery. Test issuance does not assume that income-tax status implies any particular VAT treatment.

## Test PDF

Open a test-issued draft and choose the PDF download. The current UI language selects Slovenian or English labels and date/decimal formatting. All pages show the TEST number and warn that the document is not a valid invoice. The PDF is generated only from the stored snapshot, is restricted to members of the owning organization and is served without browser caching. Catalog changes, customer renames and profile edits cannot change the issued content.

The synthetic browser regression adds a service from the catalog at 390 px,
overrides its description and unit price on the invoice, then changes the
catalog price on desktop. Reopening the invoice keeps the saved line and
total, and a new invoice picks up the new price. With TEST mode enabled,
the exercise also issues a marked TEST document and verifies the reopened
Slovenian and English PDF; with TEST disabled it stays a draft. Repeat this
against the exact final package before handoff.

PDF generation uses [Apache PDFBox 3.0.8 (Apache License 2.0)](https://pdfbox.apache.org/download.html). The bundled development font is a subset of [DejaVu Sans 2.37](https://dejavu-fonts.github.io/) provided under the [DejaVu/Bitstream Vera terms](https://dejavu-fonts.github.io/License.html), included with the font. The subset covers Latin (including Slovenian), Greek and Cyrillic; unsupported glyphs render as visible replacement characters instead of breaking the download. This does not yet include a production template, PDF archive, payment QR or delivery.

## Pre-issue readiness (read only)

A saved draft can be checked for missing seller/customer details, a plausible domestic tax number and checksum-valid Slovenian IBAN, an active domestic customer, issue/service/due dates, lines and a positive total. The date of the service is stored separately from issuance and due date and is included in new test snapshots. Until actual issuance is available, all readiness results explicitly block live issuing. No number is allocated by this check.

The [Slovenian VAT implementing regulation, article 141](https://pisrs.si/api/datoteke/integracije/427381996) and [ZDDV-1, articles 83 and 94](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) are relevant sources for the narrow starting case. See also [FURS guidance on issuing invoices](https://www.fu.gov.si/poslovni_dogodki_podjetja/izdajanje_racunov/). Some checks (including an actual-day issue date, domestic IBAN and positive total) are deliberately narrow application rules, not claims that the statute always requires them. The readiness check does not establish VAT eligibility, check a taxpayer in a register, insert an exemption clause or issue a valid invoice.

## VAT status and official ledger groundwork

An owner may record a dated VAT attestation in **Invoice VAT settings**. The first proposed scope permits only a Slovenian small-business exemption that the owner has checked for the relevant period. The start and end dates are inclusive. This is a self-attestation, not a MyBiz verification of registration, turnover or eligibility; the app makes no decision based on income-tax treatment or a postal address. Saving an unconfirmed or other status immediately supersedes the earlier attestation for future checks. Earlier records remain append-only.

Readiness checks the most recent attestation against both the service date and the intended issue date. It reports separately on invoice data and whether live issuance is enabled. The official sequence and immutable ledger tables are independent of TEST records; there is no HTTP route that allocates an official number. The internal booking transaction revalidates the latest attestation under lock and stores its reference with the immutable snapshot and number. No deployment, production issue, or communication is enabled by entering the setting.

References: [FURS VAT identification guidance](https://www.fu.gov.si/poslovni_dogodki_podjetja/identifikacija_za_ddv) and [ZDDV-1, Article 94](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701).

## Internal official booking transaction

The internal database transaction validates the draft and latest VAT attestation, allocates a separate organization/year number, and inserts the exact snapshot and attestation reference. Retrying the same reviewed draft returns the original number. TEST and official counters never interact; a TEST-issued draft is ineligible. A booked draft and its lines are locked at the database layer, and the ledger is immutable.

The SQL integration test books synthetic fixtures inside an explicitly rolled-back transaction. There is still no HTTP endpoint, production switch, official invoice download, e-invoice export or sending. Do not treat the ledger implementation as approval to issue: the final workflow still requires compliance acceptance, a preview and explicit owner confirmation.

### Final invoice review (read-only)

On a saved draft, **Končni predogled / Final review** shows the seller, buyer, bank details, dates, lines, discounts and amount that the supported booking logic would use. It requires the saved version and a currently applicable VAT attestation. The preview shares validation and snapshot construction with booking, and has no number or write side effects. It is not approval, a billable invoice or a way to turn on official issuance. Live issuance remains unavailable; the internal booking transaction requires a fingerprint of that same reviewed data. The fingerprint detects changes and does not replace signed-in ownership or a future explicit confirmation button. The bilingual preview states that it does not verify the customer’s status and that budget users need a structured e-invoice. This is a notice, not an eligibility check, recipient lookup or sending route; those remain gated by the [release checks](ACCEPTANCE.md#invoice-recipient-and-delivery-boundary-open).

When `MYBIZ_TEST_ISSUANCE=true` on a disposable development installation, the review shows **Preizkus potrditve / Confirmation rehearsal**. A signed-in owner must check that they reviewed the invoice and then explicitly submit. The server verifies CSRF, the acknowledgment, saved version and current snapshot fingerprint. Nothing is stored or issued, no number is allocated and the draft stays editable. If party details change, the dialog blocks confirmation and can refresh from the same saved draft. The refreshed view resets acknowledgment and moves focus to the heading. If the saved draft is no longer available for that version, go back and reopen the latest saved draft. With default test mode off, the control is hidden and the rehearsal POST returns 404. This is not a route to official issuance.

### Unnumbered PDF from the review (test-only)

The final review's **Prenesi vzorčni PDF / Download sample PDF** is available
only to an owner in test mode. The server verifies CSRF and recomputes the
same saved version and review fingerprint before it renders the domestic
layout. It uses the referenced logo and frozen review values, and rejects
a stale review rather than silently downloading changed data. Every page
is clearly marked as an invalid preview and has no invoice number. This
does not assign a number, book an invoice, store an original or send it.

### Booked invoice PDF sample (internal, test-only)

The internal sample renderer takes the original organization-scoped ledger entry, including its number, issue date, VAT reference and immutable snapshot. It never uses live buyer or seller profiles or an editable draft. The result is a bilingual layout sample with a distinct SAMPLE reference and a not-valid warning on every page. The internal call requires an owner and test mode; there is no download route, no production renderer and no issuance switch. The standard TEST PDF remains separate. Integration tests use an explicitly rolled-back booking and verify that the sample text remains unchanged when buyer and seller profiles are edited afterward.

### Copy to a new draft

Open a saved invoice draft or a TEST invoice and choose **Kopiraj v nov
osnutek / Copy to new draft**. It copies quantities, descriptions, units,
prices, line and document discounts as editable independent lines, without
looking up current catalog prices. The original does not change.

The copy has no number or prior invoice status, delivery, payment or contract
links. Use today's Ljubljana date and the current active customer's terms.
The service date and notes are blank so earlier period details or payment
instructions are not carried forward. If the original customer is no longer
eligible or active, choose a customer manually. Nothing is stored until you
save the new draft.

### Seller information

Use **Podatki podjetja / Company details** to maintain the seller's legal name,
street address, place, postal code, tax and registration numbers, and business
IBAN. You can save the available fields before registration; the invoice
readiness check will still report missing seller fields. The editor validates
Slovenian postal and tax formats and the IBAN checksum and strips spaces from a
valid IBAN. It will not overwrite a newer company edit from another session.
Already saved quote versions and previously issued snapshots keep their
captured seller and payment details.

### Booked domestic invoice layout rehearsal

The internal booked-sample service now exercises a distinct, low-ink invoice
layout: issue, service and due dates; captured seller and buyer; line quantities,
units and descriptions, unit prices and discounts; exact subtotal and amount;
and the captured IBAN with a plain bank-transfer label. It verifies the party
fields, date ordering, checksum and each line and document calculation before
rendering. An inconsistent ledger snapshot fails closed rather than displaying
a recalculated replacement amount. Every page includes the sample number and
invalid-document warning, including pages that continue a line. No route for
live invoices, bank QR, numbering or actual sending is added by this rendering
change; TEST invoices and quotes retain their own renderers.

The working field mapping for a Slovenian domestic supplier not identified
for VAT was checked against [Article 141 of the VAT implementing rules](https://pisrs.si/api/datoteke/integracije/427381996)
and the [VAT Act](https://pisrs.si/pregledNpb?idPredpisa=ZAKO4701).
The exemption wording is only used for the supported explicit
`SI_SMALL_BUSINESS_EXEMPT` ledger status. The sample does not infer a VAT
status from the income-tax regime or show a 0% rate. Before real issuance,
confirm the applicable treatment and exceptions, exact final numbering and
document integrity, approval by the owner, and captured payment-reference
policy. The positive sample does not certify issuance or other VAT regimes.

The internal sample archive stores the first rendered Slovenian and English
PDFs together. Each PDF is bound to the exact same-organization booked
snapshot by its language and snapshot fingerprint and has a SHA-256
calculated by PostgreSQL. Reopening the archive returns the original bytes,
not a new render; a divergent byte-level retry is refused. No sample can
declaratively be archived as a legal original or exposed through an HTTP
route. The integration test rolls back the booking and both PDFs together.
The independent [restore rehearsal](BACKUP_RESTORE.md) compares their exact
bytes after a synthetic database dump and restore.

#### Booking and sample archive transaction rehearsal

The [PostgreSQL integration test](../backend/src/test/java/si/mybiz/invoices/BookedInvoiceTransactionRehearsalTest.java)
combines the installed booking function and the internal bilingual SAMPLE
archive inside one rollback-only rehearsal. It rejects disabled mode, a viewer,
and a cross-organization draft. A failed second-language render or invalid
English payload rolls back the booking, its assigned number and all archive
rows, even after the Slovenian payload reached storage in the latter case.
The successful retry gets the first number and records the reviewed snapshot,
issuer, dates and VAT attestation link. Both PDF digests are bound to that
snapshot. Exact retries after a buyer-profile edit return identical bytes
without rendering or renumbering; a mismatched review fails. No invoice or
fixture survives the test. The join is test code only, never a live issue
entry point, legal original or delivery action.

A second test uses real concurrent transactions on a newly created schema-only
database. PostgreSQL must report that the second request is blocked while the
first renders the PDFs. Neither booking nor samples are visible from a third
connection at that point. If the first request fails, the second commits both
sample files with the first free number. If the first commits, the duplicate
returns the same number and exact stored files without rendering again. The
disposable database is dropped by CI; no live invoice endpoint is enabled.

PostgreSQL also enforces that any archived SAMPLE pair contains both languages
and that both file names and snapshot digests identify the same booked source.
The check runs at transaction commit so rendering/storage can be atomic. A
failed check leaves neither a half archive nor a booked row or its number if
they were part of the same transaction. The database test bypasses the normal
archive helper to confirm a lone PDF and a two-file pair with the wrong source
digest are rejected. Migration V27 does not rewrite existing files: it rejects
an inconsistent archive. The restore verifier checks the installed guard and
revalidates every restored pair, since a dump can load rows before its
constraints and triggers are attached. No legal issuance is enabled.
