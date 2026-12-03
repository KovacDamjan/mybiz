# Annual business overview (not the FURS return)

**Letni pregled / Annual overview** shows monthly and annual EUR totals for a selected calendar year. Use the year control or previous/next buttons. Download the same 12 months and grand totals as CSV: Slovenian uses semicolons and decimal commas; English uses commas and decimal points. The report is computed from the current database, not an archived copy of a past return.

| Series | Included | Business date |
| --- | --- | --- |
| Booked invoices | Domestic EUR bank-transfer invoices supported by the official ledger. Drafts, test invoices and credit-note drafts are excluded. Outside invoices are not imported here. | Date of issue |
| Payments received | All recorded non-voided official EUR receipts, including unapplied amounts. A receipt counts once regardless of the invoices it was allocated to. | Date the money was received |
| Recorded expenses | Active, non-archived supplier expense records, by gross amount. A record is not a payment and there is no outgoing cash series yet. | Date on the supplier document |

December 31 and January 1 belong to different report years. Invoices and receipts for the same sale can appear in different months or years. Blank months are represented by zero totals, making the comparison and CSV consistent. Exports contain only numeric totals and fixed headings, not partner data.

This is not a cash-flow statement, a determination of recognized accounting revenue or the DDD-DDD (DohDej) return. See [FURS annual reporting](ANNUAL_FURS.md) for the separate first-release acceptance requirement. Nothing is submitted.

Checks cover the actual booked invoice fixture, regular receipts and unapplied amounts, TEST/draft/void/archive exclusions, December/January boundaries, cent precision, organization/user access, both CSV formats and the bilingual mobile workflow.
