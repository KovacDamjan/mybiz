# Slovenian tax compliance — pending verification

Do not treat example figures in design discussions as law. 2027 rates, eligibility, thresholds, contribution amounts, deadlines and transition rules must be verified against official FURS and legislation before activation. Record source URL, legal basis, effective dates, verification date and reviewer. Unknown rules block final tax calculation/export; estimates explicitly labeled.

Official starting points (verify current URLs/schemas):
- https://edavki.durs.si/
- https://www.fu.gov.si/
- https://pisrs.si/
- https://spot.gov.si/

Separate recognized business revenue from cash receipts, actual expenses from normirani deductions, and assessed advances from payments. Account for adjustments and related-party/employer disclosure where required. Verify invoice mandatory fields and tax clauses by transaction type. Initial scope direct bank transfers only; cash/card fiscalization and foreign/VAT cases require separate compliance review.

DDD-DDD: obtain official applicable XML/XSD and mapping, validate structure and semantic rules, disable XXE, verify against official test environment where available, reconcile with manually verified example, archive output and submission receipt. User reviews and submits through eDavki. No assumption of available API permissions. Confirm retention periods and calendar rules.

Annual review invoice prefill (not tax calculation): a new review suggests immutable issued domestic invoice evidence net of VAT, regardless of payment, only where both the issue date and the full service period are within the selected period. Review cross-period invoices manually; the suggested total is not an accounting determination and does not add bank receipts a second time. Saved and historical revisions are not modified automatically. Existing drafts can import newly issued evidence explicitly and retain external adjustments. Do not truncate a proposed total when the review evidence limit is exceeded.

Annex 16 opens with a suggested No in a brand-new working review. That selection is editable, does not alter prior revisions, and carries no evidence until the user expressly saves the annual review as reviewed. An optional note may be provided; otherwise explicit review records the user's declaration. This is not a determination of relationships or permission to file.

For the supported part-time normirani annual working review, only the assessed/declared advance for the selected year is required in the settlement section. Cash tax payments, contributions tracked for personal records, and reconciliation notes are optional and preserved as blank when not entered. The number in Part VI row 25 is the assessed advance, not a payment sum. Do not copy employer contributions or use estimated advances as actuals. Additional evidence, if entered, must still be complete and cover the review period. See the [official return](https://www.uradni-list.si/files/RS_-2025-005-00174-OB~P001-0000.PDF#page=9) and the [regulation](https://pisrs.si/pregledPredpisa?id=PRAV11768).

The authenticated official annual-review XML readiness endpoint rechecks the latest saved revision and immutable issued invoice evidence. It does not expose an attachment while structural/business acceptance and an eDavki BETA import are unverified. The [eDavki XML registry](https://edavki.durs.si/edavkiportal/openportal/pages/technicals/formsxml.aspx) currently documents v11 through 2026 only. A 2027 working review is provisional and cannot be submitted. No credentials, connection or automatic filing are part of MyBiz. At the owner’s explicit request, a separately labelled unsigned XML preview for 2026/2027 is now downloadable only for import checking; the official export remains blocked. See [preview scope](ANNUAL_FURS.md#explicitly-requested-xml-for-import-verification-2026--2027).
