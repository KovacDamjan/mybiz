# MyBiz — requirements v0.1

## Scope
Personal independent self-hosted business application; multiple organizations and users supported by design. Initial scope: Slovenian normirani part-time sole proprietor, domestic B2B, EUR, direct bank transfer; planned 1200 EUR/month, 14400 EUR/year (planning data only). Configurable branding and company details. Slovenian interface, responsive and dark/light mode. No subscription required for core features.

## Functional requirements
- ORG: company legal details, tax/registration IDs, addresses, bank accounts, tax status and effective dates, branding; role-based membership.
- CAT: editable service/product catalog, unique codes per organization, descriptions, categories, units, prices, currencies, default discounts and tax treatment, active/archive, search, duplicate, CSV import/export; historical prices and customer-specific pricing supported by model, advanced UI later.
- PARTNER: editable customer/supplier/both profiles, contacts, addresses, tax IDs, country, payment terms, discounts, notes, linked invoices/payments/contracts, archive. Registry lookup later subject to access.
- INV: draft invoices with unlimited manually added/edited/deleted/reordered lines, catalog selection with per-line overrides, free text multiline descriptions, quantity, unit, price, line/document discounts, tax treatment, dates, terms, notes, preview, logo and configurable template; quote conversion, copy invoice, PDF, valid UPN QR, SMTP. Allocate final number only on issuance; snapshot parties and lines; immutable financial content after issuance; credit notes and linked corrections. Delivery and payment statuses separate; overdue and partial payment supported. Historical invoices unchanged by catalog edits.
- REC: contracts and recurring invoice templates, schedule and end date; generate drafts by default, idempotency per period, optional auto-issue/send only after opt-in and testing.
- FIN: payments and allocations, receivables, incoming invoices with attachments and editable expense categories, fixed asset register, separate revenue recognition and cash flows, contributions and tax advances, exports CSV/XLSX/PDF, dashboard and annual planning.
- TAX: year/effective-date versioned verified rules, normirani calculation, eligibility and VAT threshold alerts, tax calendar with holidays/deadline rules, contributions/advance reconciliation, reminders, annual close with controlled revisions, DDD-DDD mapping and a validated local XML download for the supported period, manual upload by the owner and local receipt archive. No eDavki login, integration, signing or submission from MyBiz. No unverified legal assumptions in production. Payment QR only with verified payment reference and recipient.
- DOC: attachment storage, metadata, access control, checksums, retention and backup; contracts and tax receipts.
- ADMIN: login, TOTP/recovery, roles, audit trail, settings, exports, backup and restore checks.
- Later: bank statement import and matching, e-SLOG, foreign/VAT workflows, OCR, API integrations, optional commercialization. Foreign services may trigger VAT registration even below domestic threshold; flag unsupported workflows rather than issue misleading invoices.

## Acceptance
Catalog edits never alter issued invoices; manual line overrides never alter catalog. Duplicate issuance cannot consume duplicate numbers. Partial payments reconcile. Tax calculations use independently verified fixtures for applicable year. XML structural and business validation plus eDavki test import required before export marked ready. Tenant isolation tested. Restore tested. No production deployment until security and legal checks pass.

### Payment entry acceptance

On an issued invoice and in receivables, routine confirmation records the displayed outstanding amount and today’s Ljubljana date in one action, only for money already received. The separate edit action opens prefilled fields without writing; an edited receipt is written only on save. A changed balance or date requires a fresh view, duplicate retries record at most one receipt, and simultaneous full confirmations cannot overpay. Corrections use the existing audited reversal. No money is transferred.

Default flow: reuse known values, offer a direct action for the common case, and disclose optional fields only on the explicit edit path. Keep a deliberate review only when the step needs a real decision (for example issuing an immutable invoice or permanently deleting fictional data).

### Catalog acceptance

The catalog opens on services with a prominent New service action, search and status filter. The service list shows names and exact prices first; duplicate and price history are secondary row actions. A routine new service needs only its name and price, with a default unit and generated code. Categories, units, VAT rates and CSV transfer remain directly reachable without crowding the list. Company settings have a single separate home.

Recurring contracts can be deleted only before producing documents; pausing stops future generation while retaining history. Deleting a generated, unissued draft preserves a cancellation marker for its original period, preventing silent regeneration. Issued invoices remain immutable.

Application confirmations use a shared MyBiz dialog in both languages and themes, not browser confirm prompts. The safe action is focused initially; Escape cancels and returns focus. Intent and consequence are explicit, and no new confirmation is added to ordinary one-click payment. Separate PDF/print windows and browser security controls are not application confirmation dialogs.
