# Internal annual overview

The annual overview and both exports share a single organization-scoped
report. All twelve months and annual totals distinguish booked invoices by
issue date, non-voided official-ledger receipts by receipt date (including
unallocated receipts), and recorded unarchived costs by supplier document
date. Recorded costs are not outgoing payments. This is not a DDD-DDD
return, a determination of taxable revenue, or an eDavki export.

Choose the reporting year, then download localized CSV or Excel from the
same screen. **Open print view** opens the on-screen year in a separate tab;
use **Print / save PDF** there. It includes all twelve months, the annual
totals and the explicit non-filing warning. The print view uses the loaded
report in the selected language without fetching or sending anything. The workbook contains one localized sheet with plain period
labels, numeric amounts formatted to two decimal places, a frozen header
and a calculated-on-the-server total. There are no formulas, links, macros
or user-entered text in the workbook. Because
[Excel guarantees only 15 significant digits](https://support.microsoft.com/en-us/excel/change-formula-recalculation-iteration-or-precision-in-excel),
magnitudes beyond the 15-digit cents limit are literal localized text to
preserve every cent; spreadsheet functions do not include those text cells
when summing a range. Use the already calculated annual totals for such
values. The package uses the documented
[SpreadsheetML structure](https://learn.microsoft.com/en-us/office/open-xml/spreadsheet/structure-of-a-spreadsheetml-document).

The [authenticated report tests](../scripts/annual_report_smoke.py) check
the two file headers, the package and cell types, signed-in organization
scope and exact input boundaries, with optional independent spreadsheet
reader validation. The browser suite verifies the Excel download link
and localized filename on mobile. No third-party service receives the
workbook or report data.

### Year selection

Type a four-digit reporting year (1900–9998) and press Enter or **Show**,
or use the previous/next buttons. Invalid entries are explained without
changing the displayed report or its downloads. The browser test checks
keyboard submit and navigation at mobile width, then verifies that CSV
and Excel are for the selected year.

### Business overview

The home page shows the current Ljubljana calendar year with the same
three amounts and definitions as the annual report. It does not substitute
zeros for an unavailable report, and offers a retry without hiding the
other workspaces. Receivables and tax liabilities are not implied by these
amounts and stay in their respective workspaces.

## Internal annual invoicing target

The owner can save or clear one optional EUR target for each business year.
The plan compares the saved target with booked invoice totals only; it is
not a forecast of incoming payments, taxable revenue, or DDD-DDD. The
CSV, XLSX and printable annual report still show only actual amounts.
The plan is stored separately by organization and year with a revision
guard, so two open tabs cannot silently replace the same target. Empty and
a deliberate zero differ. Amounts are exact to cents and never auto-rounded.
