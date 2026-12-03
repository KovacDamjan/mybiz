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

No annual return, tax computation or XML import is implemented or verified by this document.
