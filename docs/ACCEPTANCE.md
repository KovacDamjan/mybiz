# MyBiz release acceptance

Scope: the initial release in [SRS](SRS.md) and [Roadmap](ROADMAP.md), deployed once for a single owner on a Synology DS425+. Items explicitly marked “Later” in the SRS are not first-release acceptance criteria. The initial workflow is domestic Slovenian B2B, EUR and bank transfer. Testing uses disposable data and does not require a separate installation on the NAS. AI is deferred and is not part of this release.

Legend: **Partial** means only a subset has been implemented and verified. **Open** means the release requirement is not yet demonstrated. Replace status only after recording the named test or linked CI run.

| Area | Acceptance evidence required | Status |
| --- | --- | --- |
| Identity and organization | Login/logout, owner setup, scoped authorization, TOTP/recovery, profile and branding; denied actions and recovery tested. | Partial: login and basic organization, owner and scoping flows. |
| Catalog and partners | Edit, archive, search, pricing/history, import/export and linked records; UI and server validation, access and historical integrity tested. | Partial: basic editors, archive, price history and organization scoping. |
| Invoices, quotes and corrections | Manual/catalog lines, overrides, ordering, exact totals and locking; statutory issue rules, idempotency, PDF, UPN QR, delivery status, quote conversion and linked corrections. Test duplicate requests, stale edits, and immutability. | Partial: draft editor, pre-issue checks, owner VAT attestation, internal official booking verified with rolled-back fixtures, test numbering and bilingual TEST PDF. The final review is checked in the browser in both languages and stale review data cannot be booked. [Explicit confirmation](https://github.com/KovacDamjan/mybiz/actions/runs/47054145551) is verified in rehearsal only. Quote drafts, version-safe conversion and bilingual quote PDF preview/download are covered by authenticated and browser tests. Linked credit-note drafts are implemented; official posting, delivery and release acceptance remain open. |
| Contracts and recurring drafts | Contract lifecycle, schedule/end date, resumable and idempotent runs, default draft instead of sending. | Partial: monthly-based contract schedules and both manual and conditional automatic invoice-draft generation; no auto-issue or auto-send. |
| Finance and assets | Partial payments and reconciliation, actual expenses and attachments, assets and separate revenue/cash reporting; rounding, over-allocation and period boundaries tested. | Partial: internal EUR receipts, exact partial and multi-invoice allocation, overdue balances and void audit; incoming EUR expenses, categories, attachment integrity and archive. Assets and separate reports remain open. |
| Tax, deadlines and eDavki | Effective-dated rules backed by official sources; independent reference calculations, controlled revisions, current XML/XSD and official test import. Block unsupported or unverified workflows. | Open. |
| Documents, reports and calendar | Access-controlled attachments and retrieval, checksums, obligations, dashboard, reconciled exports and report totals; download errors and empty states tested. | Open. |
| Usability and accessibility | Apply [UI guidelines](UI_GUIDELINES.md); test core flows at desktop and mobile widths, keyboard navigation, validation, language switch, theme and feedback states. | Partial: bilingual sales workspace with responsive quote editor, visible totals and document actions; broader release UX acceptance pending. |
| Security and deployment | Owner setup without default credentials, private DB, authorized downloads, useful audits, a verified backup and restore, reboot and upgrade/rollback checks for one NAS installation. | Open for release. |

## Release gates

- Every initial SRS requirement has an implementation status, a reproducible test or acceptance check, and current evidence. A placeholder or a green smoke test alone is not feature acceptance.
- Use unit tests for business rules, PostgreSQL integration tests for persistence and concurrency, and browser tests through login and representative end-to-end tasks. Include important failure paths: bad input, denied access, double submission, stale edits, provider or service outages, and relevant empty states.
- Before calling the release ready, record passing CI and a short acceptance report covering core workflows, page widths, accessibility, known limits, and a disposable backup/restore. Do not silently drop a requirement to make the checklist green.
- The owner reviews the proposed NAS installation before deployment. No real business submission, payment, or external transfer is part of these automated tests.
