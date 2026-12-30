# Annual FURS reporting (first release)

Owner priority, updated 4 December 2026: support the annual **DDD-DDD / DohDej** workflow for the Slovenian part-time sole proprietor using normirani odhodki. The first release is **download only**: MyBiz prepares the XML for a verified tax period; the owner imports and files it manually. No eDavki login, SOAP client, direct submission, signing, or synchronization is part of MyBiz. This is separate from the internal annual reports.

## Coverage and evidence required
- Show tax year, status and supported reporting period. Start with a regular annual return; explicitly block unsupported special or partial-year returns instead of fabricating data.
- Reconcile recognized business revenue and applicable adjustments to underlying records and service periods where applicable. Keep actual cash receipts, invoiced totals and optional actual expenses visible as separate figures. None of those three figures becomes tax revenue or a deduction automatically.
- Record the authoritative normirani rules and tax treatment per year, with version/provenance and independent fixtures (including bracket boundaries and active insurance status). Show applicable advance assessments/payments and contributions separately with traceable inputs; do not subtract actual expenses or contributions as additional deductions in the normirani calculation.
- Provide an annual review showing what was included or excluded and flag incomplete inputs. Keep versioned corrections. Generate a controlled draft and only enable XML export after official-schema validation, business-rule reconciliation and a successful test import in eDavki for the targeted reporting year, using approved synthetic data. The owner performs any real filing manually. Store their submitted return and receipt without sending anything.
- Cover the ordinary deadline in the obligation calendar. The official portal states 31 March for the preceding year; confirm the specific year, applicability and any exceptional deadlines before reminders or release.

## Official starting points verified on 3 December 2026
- [eDavki DDD filing guidance](https://edavki.durs.si/EDavkiPortal/openportal/CommonPages/Opdynp/PageC.aspx?category=dohodek_iz_dejavnosti_obracun_fod)
- [FURS instructions for preparing the return](https://www.fu.gov.si/poslovni_dogodki_podjetja/obracun_akontacije_dohodnine_in_dohodnine_od_dohodka_iz_dejavnosti)
- [eDavki XML schema registry](https://edavki.durs.si/EDavkiPortal/openportal/pages/technicals/FormsXml.aspx), lists DDD-DDD v11 for periods through 31 December 2026 as checked; re-verify the relevant year and form before implementation and acceptance.
- [AJPES reporting scope](https://www.ajpes.si/Letna_porocila/Predlozitev/Podjetniki/Predpisi): the AJPES annual accounts filing is not the normirani sole proprietor's DDD-DDD requirement.

## Implemented working review

The **FURS** workspace stores year-specific inputs. Choose the selected period, explicitly provide method and insurance status, record accounting revenue with its source, an optional reconciliation adjustment with its explanation, and separate assessed advances, paid advances, and contributions. Zero is explicit; blank means unknown. The internal report is never used to prefill amounts.

Optional directional adjustment evidence records increases and decreases as
separate non-negative cent amounts, with the source covering both. The
[published Part VI methodology](https://pisrs.si/api/datoteke/integracije/262765627#page=14)
uses separate totals; one net amount cannot tell which directions occurred.
Explicit zero is distinct from an unknown amount. If an earlier net memo
is also supplied, an exact mismatch blocks marking the inputs reviewed.
Equal nonzero movements stay separate even when their net difference is
zero. Older reviews are not rewritten or split automatically. This is
local evidence only: MyBiz does not classify the movements, determine
tax-recognized revenue, or populate those lines in a return.

The [reconciliation aid](REVENUE_RECONCILIATION.md) can retain selected booked invoices and manual external evidence in a revision. The entered accounting revenue remains explicit and must match its evidence total when individual items are present.

The owner can save an incomplete draft, including a partial year or a different regime, but those cases cannot be marked reviewed. To mark inputs reviewed, the supported regular-year profile and sources must be present and explicitly confirmed. Every save creates an append-only version; concurrent stale writes are rejected and older revisions are read-only. A stale save leaves the current edits open and offers to load the latest version only after explicit discard confirmation. The save response distinguishes that conflict from an invoice already reviewed under a different year or a reused save request, without reporting another year's records. In the browser rehearsal, a dropped response after a successful database commit preserves the unsaved form. Retrying the same save reuses the exact request and returns one saved revision, not a second one. This is a local review, not evidence that the tax profile or figures have been accepted by FURS.

## Annex 16 working evidence

Use the [official eDavki Annex 16 form and methodology](https://edavki.durs.si/OpenPortal/Dokumenti/ddd_ddd_p16.i.sl.pdf) as the reference for local evidence, without assuming a schema or law for future years. In the annual revision, explicitly record no applicable revenue plus its basis, or list the counterparties with name, domestic tax number, an owner-confirmed A/B/C classification, exact positive EUR and a source. The tool does not determine legal relationships, treat these amounts as extra revenue, or infer tax treatment. One counterparty is supported once per year in this working profile; separately verify ambiguous/overlapping classifications, foreign identifiers and unsupported adjustments before preparing any return. Subtotals and total are calculated exactly and remain separate from total accounting revenue. Prior reviewed revisions stay unchanged: the missing disclosure is shown as a current check, never silently treated as a zero. The filing gate and year-specific acceptance requirements remain unchanged.

The separate [local archive](FILING_ARCHIVE.md) stores copies of already-filed returns and original XML receipts. The separate [obligations calendar](TAX_CALENDAR.md) shows regular dates using the confirmed effective registration date; reminder delivery is not implemented. This workspace does not calculate tax, generate annual returns or import XML into eDavki. The official law and eDavki acceptance gates above still apply.

### Internal arithmetic reference, regular 2026 part-time case

The package-private arithmetic reference is not connected to the workspace,
any HTTP route, a live taxpayer or XML generation. It works only for the
reviewed full 2026 calendar year, the explicitly confirmed below-threshold
self-employment insurance profile, the normirani regime and no adjustments
or special treatment. It refuses 2027, incomplete or changed regimes and
unknown data. It does not decide eligibility or convert an ordinary
part-time description into evidence of the statutory insurance threshold.

The candidate apportions expenses by the marginal revenue bands in
[ZDoh-2, Article 59](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4697)
and the [FURS guide for new businesses](https://www.fu.gov.si/fileadmin/Internet/Davki_in_druge_dajatve/Podrocja/Dohodnina/Dohodek_iz_dejavnosti/Opis/Davki_za_zacetnike_-_fizicne_osebe_ki_opravljajo_dejavnost.pdf).
It then applies the marginal rates to the resulting base using
[ZPZR Article 7](https://pisrs.si/api/datoteke/integracije/400056166#page=5)
and the [FURS 2026 arithmetic guidance](https://www.gov.si/novice/2025-11-24-novosti-pri-ugotavljanju-davcne-osnove-z-upostevanjem-normiranih-odhodkih-v-letu-2026/).
Reference date: 3 December 2026. Tests compare explicit expected amounts
on each side of the revenue and base thresholds and retain exact fractions
instead of assuming the filing system's cent rounding. The result is gross
income-tax arithmetic only, not a balance after advances or a payment
instruction. Special tax additions, deductions or treatment are outside
this reference. Do not enable it for production pending confirmation of the
applicable rules, verified form mapping and rounding, official synthetic
import and the statutory and deployment acceptance conditions above.

## DDD-DDD v11 structural evidence (2026-12-03)

[eDavki's version registry](https://edavki.durs.si/EDavkiPortal/openportal/pages/technicals/FormsXml.aspx)
lists v11 for periods from 2018 through 2026. **That registry range is not
MyBiz support.** The offline fixture covers a regular full calendar year 2026
only; no structural result is accepted as evidence for 2027 or partial years.
The form and methodology are separate authority from XSD annotations: review
the [Pravilnik](https://pisrs.si/pregledPredpisa?id=PRAV11768) and its
[2025 amendment](https://pisrs.si/pregledPredpisa?id=PRAV15636), especially
Priloga 1 and Priloga 2, together with the tax-year-specific law and guidance.

| Form position | Verified v11 path (relative to `body/DDD_DDD`) | Input or gate |
| --- | --- | --- |
| Period and method | `PeriodStart`, `PeriodEnd`, `VrstaOdhodkov` | `xs:dateTime`; schema literal `Normirani`. Business validation must enforce the supported year and period separately. |
| Part VI 1, 2, 3, 4 | `Att01n/E10`, `E30`, `E90`, `E130` | Accounting revenue, decreases, increases, and tax-recognized revenue. Do not copy a single net adjustment into one of the two totals or silently infer statutory adjustments. |
| Part VI 8, 9, 13, 16, 20, 23 | `Att01n/E500`, `E510`, `E630`, `E763`, `E780`, `E810` | Normirani expenses, difference, base, taxable base, gross tax and tax liability. The schema's legacy annotation about an 80% rate is not the 2026 calculation. |
| Part VI 25, 26, 27 | `Att01n/E830`, `E840`, `E850` | Assessed advances (not cash paid), balance due and overassessment. Review sign, zero-versus-nil and payment treatment in the applicable methodology and official test cases. |
| Annex 16 | `EnclosedAtt16`, `Att16/Table/RowData` | `RelatedPersonName`, `TaxNo`, `RelationType` A/B/C, `E10`, and the A/B/C and combined sums on `Att16`. Relation eligibility and the filing obligation are business rules, not enforced by the schema. |

Insurance facts, the assessed period and owner profile need independent
confirmation. Do not populate `InsuranceA`/`InsuranceB`, `NormRate`,
contribution fields or section IV flags from the local “part-time” label.
`money` has an XSD `fractionDigits=2` value constraint; that does not
specify when to round a subcent result, tie-breaking, or legal rounding order.
The arithmetic reference still retains exact decimals. Leave rounding and
official return output disabled until reviewed against authoritative examples.

To repeat the **local structural probe**, download the original
[DDD_DDD_11.xsd](https://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd) and
[EDP-Common-1.xsd](https://edavki.durs.si/Documents/Schemas/EDP-Common-1.xsd)
into one cache directory, preserving original bytes. With Python 3 and
`lxml` already installed, run
`python3 scripts/test-ddd-v11-schema.py /path/to/that/cache`.
The probe verifies both SHA-256 pins, compiles the root and its one local
dependency offline, and accepts only its in-memory synthetic fixtures as
inputs. It checks cases with and without Annex 16 and rejects a missing
required field, date without time, unsupported Annex 16 enum and a true
third fractional digit. It demonstrates that XSD alone accepts a structurally
valid 2027 period and an incorrect balance. It emits no XML file, does not
connect to eDavki, and is not an exporter. Official business rules and a
successful authorized synthetic import are still separate release gates.

### Independent Part VI business reconciliation fixture

A test-source-only comparison rechecks ten stated Part VI amounts for an
invented regular full-year 2026 case. Revenue and the two separate adjustment
amounts must be explicit; even nonzero increases and decreases that net to zero
are outside this profile. Assessed advances (E830) require independent evidence
for the exact period; a confirmed zero differs from missing evidence. Actual
cash paid is tracked separately in the fixture and does not change any compared
line. A sub-cent exact value blocks the comparison rather than guessing how to
round. The [published Part VI methodology](https://www.uradni-list.si/_pdf/2025/Ur/u2025005.pdf#page=29)
supports the assessed-versus-paid distinction; the 2026 arithmetic reference
above provides the independently tested rates. See
[`Ddd2026ReconciliationFixtureTest`](../backend/src/test/java/si/mybiz/tax/Ddd2026ReconciliationFixtureTest.java).

The comparison does **not** fill E810, E840 or E850, determine a liability or
bank payment, interpret evidence for a real taxpayer, or construct XML. It is
not wired into the review UI or the deploying jar. Legal rounding, final 2026
law, Annex 16 classification, official test import and the separately verified
2027 version remain open.


### In-app reference to part VI (2026 only)

The annual FURS view labels the owner's inputs for positions 1, 2, 3 and 25.
It explicitly distinguishes saved revisions from unsaved changes and an
unknown amount from an entered zero. An older net memo is not treated as
directional evidence, and cash advances paid do not appear in position 25.
Other selected years keep the working form without suggesting a verified
year-specific mapping. There is no computed tax, XML or submit action.

## Local print view

Open the print view from a saved revision, including a historical revision.
Unsaved edits cannot be printed as a saved review. The browser can print
the view or save it as PDF using its own dialog. The view identifies the
year, revision and status, separates assessed advances from cash paid,
and shows missing values distinctly from zero. It gives the Annex 16
finding or entry count without printing counterparties' names and tax
numbers. No archived attachments are copied. The printout is a working
summary, explicitly not an official return, and has no filing action.


The field reference marks available amounts whose source is missing. In the
working form for any selected year, the owner can record **separate
assessed-advance evidence** with
the start/end dates and source. No dates are inferred (the owner may
explicitly copy the review dates when the evidence matches); a payment memo
is not substituted. New incomplete or mismatched evidence can be saved as a
draft but stops that revision from being marked reviewed. Old reviews with
no such evidence remain unchanged and do not get a positive source indicator.
A source indicator means an entry was provided; MyBiz does not verify its
authenticity or accept a real return. Only the 2026 reference displays these
inputs alongside position 25; storing evidence for 2027 does not imply a
verified form mapping, calculation or export for that year.


A test-source-only adapter reads back a saved 2026 working review and captures
exactly E10, E30, E90 and E830. It requires separately sourced evidence even
when a local review could be marked reviewed without it, and refuses a draft
or a different year. Its result has no derived amounts, person data, XML
serialization, file download or submit path. The disposable PostgreSQL test
reads the actual persisted revision through the annual-review controller;
a later draft cannot change it, and all test rows roll back.


For the offline bridge rehearsal, give the PostgreSQL-backed synthetic test
an empty private scratch directory via `MYBIZ_DDD_CAPTURE_FIXTURE_DIR`.
After it rolls back, the input-only JSON fixture contains four amounts and
no identities. Pass it to `scripts/test-ddd-v11-schema.py` with
`--captured-fixture`. The bridge inserts just those amounts into an
in-memory envelope against both pinned official schemas, then serializes,
reparses and verifies the exact values. Other Part VI amounts are nil, not
calculated, copied from the structural example or set to zero. This
deliberately incomplete sample is **not** an importable filing and no XML
file is written. Do not send it to beta or production eDavki.

### Review checklist

“What is missing” appears above the form. Current editable reviews link each
outstanding item to the relevant field or section; keyboard navigation focuses
it without saving, changing the tax year, or leaving any unsaved inputs behind.
Historical and read-only revisions show the same checks as text. Completing
the checklist only makes the working inputs ready for review; it does not
unlock XML or certify a tax return.

### Part VI wire component

The v11 rehearsal serializes the four reviewed amount fields or the exact
ten fields of the independently checked full-year synthetic calculation.
Java emits the section in schema order and distinguishes explicit cents
(including zero) from the structural `xsi:nil` placeholders. It rejects
unknown fields, noncanonical decimals, missing values and any supplied
settlement fields (`E810`, `E840`, `E850`). It does not choose how a
real return should represent unavailable or inactive fields.

The PostgreSQL-to-download test takes the ten-field section emitted by Java
and checks it against the separately assembled Python fixture before adding
it to the unsigned synthetic envelope. The assembled file is checked against
the pinned official schema before and after the loopback download, with
and without Annex 16. The amount from an initial estimate or a payment
receipt cannot replace the saved assessed amount. There is no app export
endpoint and no assumption about 2027 or actual annual settlement.

Both v11 components are test sources. CI opens the actual Docker backend JAR
in both test-issuance settings and checks that the working annual-review
controller is present but no DDD rehearsal classes are packaged. This is
a packaging guard, not a substitute for portal import acceptance.

### Annex 16 wire component

The 2026 rehearsal now serializes Annex 16 directly from its saved Java
snapshot, separately from the taxpayer envelope or Part VI calculation. The
[official v11 schema](https://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd)
limits a related person or employer's name to 93 Unicode characters. The
serializer refuses longer names instead of truncating the saved evidence.
The 2026 working review flags the affected name in both languages and keeps
the entire saved value. It does not impose the v11 limit on other reporting years.
It preserves the exact rows and recomputes category totals in cents, without
copying working notes or source references. An explicit saved finding of
“none” emits no fragment; an undetermined finding is not treated as “none”.

The disposable PostgreSQL test feeds these bytes into the offline probe. The
probe compares them with an independently assembled fixture, validates the
assembled envelope against the pinned XSD and repeats validation after the
temporary synthetic download. No app route, eDavki connection or filing
authorization is attached to this component.

### First year with a later start

Keep two separate release cases for a continuing sole proprietor: a confirmed
1 January start (full calendar year), and a synthetic 11 January start (short
initial period through 31 December). [Article 296 of ZDavP-2](https://pisrs.si/pregledNpb?idPredpisa=ZAKO4703)
distinguishes starting mid-year from a full year. A suggested registration
date is not evidence; obtain the actual first reporting period and reconcile it
against the dates shown for the taxpayer in eDavki before a supported manual XML export.
Never substitute 1 January or annualize amounts to force the full-year path.

Acceptance for the synthetic later start: preserve the exact start and end on
save/reopen and revision history, flag invoice evidence before the start, bind
assessed advances to the same period, and refuse a full-year XML substitute.
Test the full-year and short-year paths independently under the applicable year's
verified rules and schema. The working form now shows a later start already
recorded in the obligations calendar for the selected year. The owner can copy
it into the start field without changing the end, figures or separate assessment
period. A mismatched start cannot be marked reviewed; the shortened first year
itself is still draft-only. Prior revisions are not changed. The working form flags issue and service dates outside the
selected dates, both while choosing an invoice and after it is added. A
flag does not drop the document, change the total or assign tax recognition;
it calls out evidence to check independently before filing. An initial DD-IPDO
estimate can be recorded with an explicit amount and source in the working
review. It is planning data only, stored and printed separately from
assessed advances or payments. None of those three amounts substitutes for
another; the estimate does not change the DDD-DDD field mapping. Today the shorter period remains draft-only, and neither case
can download a production return. This checklist does not establish a
registration date, a reporting period or a tax rate for any owner.

The offline schema rehearsal now round-trips a separate, fixed synthetic
interval (1 February to 31 December 2026), with reviewed input fields only.
The same structural schema also accepts changed dates; the rehearsal rejects
those bytes against the exact expected interval after downloading. The regular-year
fixture rejects the shortened interval, and its calculated values cannot be
used in the shortened probe. This tests serialization and transport only, not
partial-year filing policy, calculations, acceptance or export availability.

### Manual XML download status

The bilingual annual workflow shows the selected tax year, whether export rules
are still under verification or no verified export is available for that year,
and the current preparation state (draft, unsaved, reviewed or historical).
Neither reviewing inputs nor opening a historical revision unlocks an XML file.
There is no download action until verified support is wired on the server. The
owner, not MyBiz, will import the file manually.

### Comparing the saved tax profile, dates, amounts and Annex 16

The FURS history compares a saved revision with its predecessor in the same
year. It shows changes to the saved tax regime and insurance status in the
selected language, without inferring which status legally applies. It also
shows changed periods (return and advance evidence separately) and amounts. Blank and explicit
zero remain distinct; equivalent decimal formats count as equal. It also
shows when the saved Annex 16 finding or declared entry count changed;
an explicit finding of no such revenue is not the same as a missing finding.
The comparison does not expose or compare the Annex 16 rows, identifiers or
evidence, does not include unsaved edits, and performs no tax calculation or
official export.

## BETA eDavki acceptance path

FURS publishes a separate [BETA portal](https://beta.edavki.durs.si/).
The [BETA access instructions](https://beta.edavki.durs.si/EdavkiPortal/OpenPortal/CommonPages/Opdynp/PageD.aspx?category=beta_edavki_cp)
require separate registration and permissions; production records and access
are not synchronized. Confirm an authorized synthetic BETA profile before
any portal test. Work on the local download independently; using the app
never requires BETA registration. A manual BETA import, where authorized,
can verify the file without adding any portal integration. Follow the [DDD-DDD instructions](https://edavki.durs.si/EdavkiPortal/PersonalPortal/Pages/Help/sl/Documents_New_DDD_DDD.htm).
A successful local schema check is not acceptance
of this form or year. No signed submission or production call is needed for
the manual validation gate, and no credentials belong in the repository.

1. **Offline regression.** The TEST CI job runs the roll-back-only PostgreSQL
   fixtures through the XML check, against the byte-pinned official XSDs, and
   checks all three settlement directions separately. It fetches public schema
   files only. A fixed synthetic XML attachment is transferred on loopback
   to a temporary directory, reopened and verified byte-for-byte, checked
   against both locked schemas and the expected Part VI/Annex 16 values,
   then deleted. No file is retained as a CI artifact or sent to eDavki.
   Both attachment variants are tested from saved data: an explicit NONE
   finding produces a false inclusion flag and no Annex 16 element, while
   DECLARED carries the exact reviewed rows. A missing finding is never
   interpreted as NONE. The offline fixture has no taxpayer number and is
   not an upload candidate.
   The database-derived probes also pin the whole synthetic assessment profile
   and distinguish omitted values encoded as nil from explicit amounts. Tests
   reject schema-valid changes to residency, insurance, regular assessment and
   attachment flags. These guards freeze the fixture, not the live portal rules.
2. **Before an authorized BETA rehearsal.** Record the release commit, exact
   supported year/period, verified rules and intended scenario, approved
   synthetic BETA subject, the reviewed version of the XSD, and independently
   expected form totals. Prepare a distinct BETA-only candidate; never reuse an
   offline probe or actual records. Keep open questions about E850 sign,
   nil versus explicit zero, and rounding separate from structural validity.
3. **Manual portal validation (not done).** First confirm the hostname is
   `beta.edavki.durs.si`, the synthetic subject is selected, and the operator
   has explicitly authorized the import and validation-only steps. The DDD-DDD
   guide distinguishes `Uvozi dokument` and the initial `Oddaj` validation
   step from `Oddaj vlogo`, `Nadaljuj` past warnings, and `Podpis`. Stop
   at the validation result, or earlier if the current portal does not clearly
   separate validation from submission. Do not sign, submit, or call SOAP.
4. **Evidence and release gate.** Record the date, release commit, schema
   digest, case, and validation outcome with exact error/warning codes, but no
   identifiers or payloads. Compare the portal's results to the independent
   expected amounts. Repeat for positive, negative and zero settlement and
   Annex 16 included/absent before supporting those variants. Treat warnings,
   missing results, and material differences as unresolved, not as a pass.
   Record a structural-only pass separately from BETA acceptance.


A second fixed 2026 rehearsal with explicitly confirmed zero adjustments
builds six additional Part VI values from the reviewed inputs: recognized
revenue, normirani expenses, three base/difference fields and gross tax.
Only cent-exact reference results are admitted. Independently pinned
expected figures detect drift when the ten values are serialized and parsed
against the official schema. Use the same scratch setup and
`--calculated-fixture ddd-2026-synthetic-calculation.json` for the offline
check. It still leaves liability, either settlement direction, unaudited
rounding and all non-rehearsed cases out, and sends nothing to eDavki.


A third frozen synthetic replay reads saved Annex 16 rows and totals from
the annual-review controller. It serializes the A/B/C rows and cent-exact
subtotals without transferring local source notes, and verifies that the
overall revenue in Part VI is unchanged. The probe also refuses a
changed relationship code, an inconsistent sum, an incorrect inclusion
flag or a changed Part VI value even when the XML schema accepts the
structure. Use `--annex-fixture` with `--calculated-fixture` in the
offline scratch run. This does not classify parties or establish that a
complete annual return will be accepted in eDavki.

### Isolated Part VI settlement comparisons

The [published normirani form, positions 20–27](https://www.uradni-list.si/files/RS_-2025-005-00174-OB~P001-0000.PDF#page=9)
and the pinned v11 schema describe the signed comparison of positions
23, 24 and 25. An offline test checks a fictional domestic case with
independently stated zeros for foreign credit, its adjustment and
withholding; missing or nonzero special items and sub-cent inputs are
rejected. It covers amounts below, above and exactly equal to the
assessment, plus a one-cent difference on either side. Recorded cash paid
never replaces position 25, including if cash equals the synthetic tax.

The result is a checked arithmetic direction for the fixture only, not a
payment or refund instruction or a claim that the portal will accept an
XML representation for the inactive field or the excess amount. The probe
intentionally leaves E810/E840/E850 out of the database-to-XML bridge
until representation and applicable year rules can be verified.


The offline schema characterization now verifies the wire ambiguity rather
than guessing: the v11 XSD accepts either sign for a populated E850,
explicit zero or nil, and even both balance branches populated together.
It rejects extra fractional precision, a decimal comma, or scientific
notation. These cases are deliberately not portal-ready examples. The
download rehearsal also asserts UTF-8 XML starts at the declaration with
no leading bytes, consistent with the
[eDavki import FAQ](https://edavki.durs.si/EdavkiPortal/OpenPortal/Pages/Faq/Faq.aspx?qq=ddd).
No application export, import or integration was added.

### Temporary 2027 working view

At Damjan’s request, the internal review for 2027 can show the same four Part VI reference rows as the 2026 view, clearly labelled as a working comparison with the 2026 form. It only displays saved or unsaved inputs for the selected 2027 review. It does not infer a 2027 rule, calculate tax, change the validation state, generate XML or use eDavki. The v11 wire format remains a 2026 reference only. Other unverified years do not show those rows.

### Completeness before XML preparation

The latest annual review checks available same-period issued invoices and
credit notes and shows how many are not included. One click imports the
missing documents without replacing a saved revision, and a repeated import
of unchanged evidence does not make the review dirty. The reviewed 2026 XML
readiness check independently reads the entire overlapping official document
set for the organization, including signed credit notes, rather than only
the selected IDs. Missing documents, changed immutable data or service
periods crossing the year boundary cannot silently pass. An explicitly
sourced zero is distinguishable from an empty, unexplained positive amount.
The download gate is unchanged: business and authorized eDavki acceptance
remain necessary. No rule for tax recognition or settlement is inferred.

### Explicitly requested XML for import verification (2026 / 2027)

On 30 December 2026 Damjan requested a local XML file even before eDavki
acceptance, to check it himself. Use **Prenesi XML za preverjanje** on the
latest saved annual review. This is a separate, unsigned, owner-only
download at `ddd-xml/preview?revision=…`; the official filing-ready
`ddd-xml` endpoint still refuses export. Save the selected period, normirani
regime, part-time status and actual accounting revenue; a saved draft is
enough. It uses company settings for the taxpayer header and only the
saved annual inputs. Never transmit the file or sign/submit it.

Both 2026 and 2027 use the published **2026 v11** schema for checking only.
The exact bytes of [DDD_DDD_11.xsd](https://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd)
and [EDP-Common-1.xsd](https://edavki.durs.si/Documents/Schemas/EDP-Common-1.xsd)
are stored as compressed base64 resources; pins are checked before compiling
the schema and no external network/entity resolution is allowed. All
downloaded previews must pass XSD validation. This is not a guarantee of
business validation or applicability in 2027. The file is labelled
`PREVERJANJE` and embeds a preview marker in the XML comment and program field.

The full-year estimate uses the existing 2026 reference for a regular
resident part-time normirani sole proprietor (no special treatments, foreign
credits or withholding). The selected organization's tax number and address
are used when representable. Where directional adjustments are absent, zero
is a preview assumption; an unresolved nonzero net memo cannot supply two
directional amounts. Partial-year previews preserve the exact dates and
available inputs without guessing annualisation. Assessed advances come from
the saved assessment, never cash paid or initial estimate. The E850 amount
uses the signed negative balance per the schema documentation. Cent rounding
is HALF_UP for the preview only. For a full-year next-year estimate, apply
the same provisional rates and [FURS's 400 EUR monthly/quarterly threshold](https://www.fu.gov.si/poslovni_dogodki_podjetja/dolocitev_obveznosti_akontacije_davka/).
Missing fields stay nil or omitted; no tax ID is fabricated. A saved complete
Annex 16 carries its exact entries and totals; an unclear finding is omitted.

Review the assumptions and compare with eDavki's calculations. Use the
[official XML import instructions](https://edavki.durs.si/EdavkiPortal/PersonalPortal/%5B360253%5D/Pages/Help/sl/Documents_New_DDD_DDD.htm)
and stop at the validation result, before continuing past warnings or
signing/submitting. Keep official export unavailable until full verification.
