# Fixed asset register

The bilingual **Fixed assets / Osnovna sredstva** workspace records acquisitions, additions to acquisition cost and disposals. It does not choose which item qualifies as a fixed asset, calculate depreciation, change a tax base or file anything.

- An acquisition has an organization-local sequential register number, description, acquisition date, exact EUR acquisition cost, and document reference. The number is allocated on save, retried safely, never reused and kept even if the record is voided.
- Record an increase with its date, exact amount and supporting document reference. Record disposal with the date and document reference. Movements are shown in append order, with nondecreasing dates. Post-disposal movement is blocked except for voiding an erroneous whole record.
- Link a stored incoming expense optionally for acquisition or increase, including an archived expense. A link opens that record and its attachments without copying files or affecting the expense amount. The entered amount is explicit: a single invoice can cover more than one asset, and the app does not infer a capitalized amount from the invoice total.
- Voiding an erroneous whole record requires a reason. The history remains and the entry is visibly invalid. If needed, register a replacement with a new number. Voiding is not disposal. Neither the asset record nor its movement history can be overwritten or deleted.
- Search by description, register number or document reference and filter active, disposed or voided assets. A future report can add as-of views and export; the current UI shows the recorded acquisition cost history, not net book value or cash flow.

The register fields follow the inventory and history described in [Article 6 of the Slovenian bookkeeping rule](https://pisrs.si/api/datoteke/integracije/469063677#page=2). Statutory applicability, accounting classification, financial reports and tax filing remain separate release checks.

The smoke suite verifies tenant/CSRF checks, chronology and stale edits, amounts and same-request retries, concurrent numbering, linked invoices and archived links, add/dispose/void, and the bilingual mobile workflow. A separate PostgreSQL check asserts register and movement history protection.
