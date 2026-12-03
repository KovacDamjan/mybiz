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

PDF generation uses [Apache PDFBox 3.0.8 (Apache License 2.0)](https://pdfbox.apache.org/download.html). The bundled development font is a subset of [DejaVu Sans 2.37](https://dejavu-fonts.github.io/) provided under the [DejaVu/Bitstream Vera terms](https://dejavu-fonts.github.io/License.html), included with the font. The subset covers Latin (including Slovenian), Greek and Cyrillic; unsupported glyphs render as visible replacement characters instead of breaking the download. This does not yet include a production template, PDF archive, payment QR or delivery.

## Pre-issue readiness (read only)

A saved draft can be checked for missing seller/customer details, a plausible domestic tax number and checksum-valid Slovenian IBAN, an active domestic customer, issue/service/due dates, lines and a positive total. The date of the service is stored separately from issuance and due date and is included in new test snapshots. Until actual issuance is available, all readiness results explicitly block live issuing. No number is allocated by this check.

The [Slovenian VAT implementing regulation, article 141](https://pisrs.si/api/datoteke/integracije/427381996) and [ZDDV-1, articles 83 and 94](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) are relevant sources for the narrow starting case. See also [FURS guidance on issuing invoices](https://www.fu.gov.si/poslovni_dogodki_podjetja/izdajanje_racunov/). Some checks (including an actual-day issue date, domestic IBAN and positive total) are deliberately narrow application rules, not claims that the statute always requires them. The readiness check does not establish VAT eligibility, check a taxpayer in a register, insert an exemption clause or issue a valid invoice.
