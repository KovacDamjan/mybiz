# Annual FURS reporting (first release)

Owner priority, 3 December 2026: support the annual **DDD-DDD / DohDej** workflow for the Slovenian part-time sole proprietor using normirani odhodki. This is a separate release requirement from the internal annual cash and invoice reports.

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

The [reconciliation aid](REVENUE_RECONCILIATION.md) can retain selected booked invoices and manual external evidence in a revision. The entered accounting revenue remains explicit and must match its evidence total when individual items are present.

The owner can save an incomplete draft, including a partial year or a different regime, but those cases cannot be marked reviewed. To mark inputs reviewed, the supported regular-year profile and sources must be present and explicitly confirmed. Every save creates an append-only version; concurrent stale writes are rejected and older revisions are read-only. This is a local review, not evidence that the tax profile or figures have been accepted by FURS.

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
