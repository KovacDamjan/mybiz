# Incoming expenses
A separate **Expenses** workspace records supplier invoices and receipts in EUR. This is an internal gross-cost record, not a supplier payment, tax posting, VAT deduction or amount used for a return. Tax treatment and the reporting model are separate work.

- Maintain named expense categories in the workspace. Rename or deactivate them without unlinking existing records. Inactive categories and inactive suppliers cannot be assigned to new entries. Start by adding an active supplier under Partners and a category under Expenses.
- Record a document date, supplier, category, short description, exact gross amount, and optionally a supplier reference, due date and note. An entered reference is unique per supplier among active records (case-insensitive). Search by supplier, reference or description, and filter by category, document year and archive.
- Editing checks the saved version. Archiving takes a record out of the active register without deleting it or its files. The original captured supplier name stays visible after edits in Partners.
- Attach PDF, JPEG or PNG after saving (8 MiB each, at most 10 per expense). Type detection checks the file signature, not file semantics or malware. Files are stored with their checksums inside PostgreSQL and downloaded as attachments by authorized organization members. The app does not open them inline or send them to third parties. Use a scanner or trusted files; this is not a malware scanning service. Names are normalized for safe downloading.
- PostgreSQL backups must include attachment data. The internal reverse proxy limits this upload route to 8 MiB. If another proxy fronts the NAS installation, configure its upload cap accordingly and verify through the final URL. Do not expose the backend directly.

The finance smoke validates scope, writes with CSRF, exact EUR, versions, duplicate document references, filters, upload integrity, signature and size checks, and persistence after archive. Chromium runs the category, invoice, attachment, search and archive flow in both interface languages at phone width.

## Internal Excel export

The expense register downloads one XLSX for the selected Active or Archive view,
using the same supplier/number/description search, category and document-year
filters as the list. It includes all matches, not just the current page. Narrow
the filters if more than 2,000 records match; the export refuses to truncate the
results silently. A blank year includes all years; an incomplete or invalid year
cannot be exported.

The file lists document and due dates, supplier, document number, category,
description and exact gross EUR amount. It excludes notes, attachments and
internal IDs. Numbers normally remain numeric, but values above Excel's
15-digit cents precision are literal localized text. User-entered text is
stored as text rather than formulas. The file is for internal record keeping,
not a payment record or a DDD-DDD return.
