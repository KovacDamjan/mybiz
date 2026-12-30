# Receivables and receipts

In **Finance**, review outstanding, overdue, partial and paid booked invoices. Amounts and due dates are read from locked invoice snapshots. Register an already received EUR bank transfer with its customer, date, amount and optional note. Allocate it to one or more eligible invoices of that customer; any remainder stays unallocated and can be matched later. The same receipt or allocation request can be retried without duplication. This workflow does not contact a bank, send money, or send an invoice or receipt.

An allocation requires a supported booked invoice from the same organization and the same ledger (TEST or official). In this initial workflow a receipt cannot be allocated to an invoice issued after its receipt date; prepayments can be logged as unallocated but need a separate approved matching workflow. Future receipt dates and foreign currencies are rejected. An organization-level transaction lock prevents concurrent allocations from exceeding an invoice balance or the amount received. The source invoice and its numbering are not changed. Draft invoices and credit-note drafts do not affect these balances.

Void an erroneous receipt with a reason. The receipt and all allocations remain in the audit history; active balances are restored without any refund action. Only owners can record, allocate and void. TEST records are separate and available only in the explicitly enabled test configuration. The official integration test uses rolled-back synthetic booked fixtures; it does not activate issuance or make a compliance determination.

The read-only official receivables summary totals all remaining booked
invoice balances, not just the current page. Overdue is the part with a due
date strictly before today in Ljubljana. It excludes TEST invoices, credits
that are still drafts, and unapplied receipts. It is not revenue or a cash
forecast. The authenticated endpoint returns exact EUR cent amounts and
never offers a TEST mode.

On the MyBiz home page, **Receivables** displays the two totals separately
from the annual figures. Use **Open Finance** to see individual invoices.
The dashboard refreshes its totals when returning to the home page and
shows a retry instead of a zero when the balance cannot be loaded.

Issued exempt credit notes now reduce outstanding amounts in the same organization
lock as receipt allocation. An outstanding balance never becomes negative; excess
received money is shown as overpayment separately. No receipt is deleted, edited,
or refunded by a credit. The annual business overview shows the issued credit
as a negative document amount, separately from received money.
