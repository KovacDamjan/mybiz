# Linked credit-note drafts

Open **Dobropisi / Credit notes**, choose a booked invoice and enter a reason and the quantity to credit on each affected line. Use all quantities for a full draft. Test sources are offered only when the explicit test configuration is enabled and cannot be promoted into the official path.

The editor reads the immutable source invoice, including its buyer, issue date, reference and line amounts. Saving adds a separate versioned draft and never edits the invoice, allocates a number, creates a payment, changes a tax or finance balance, or sends a document. The database prevents switching the linked source. The draft is not an issued credit note.

The current draft calculation supports domestic EUR bank-transfer snapshots (the currently supported exempt status for official sources). It allocates the original document discount by differences of cumulative rounded line totals; selecting all original quantities reproduces the original amount exactly. Partial quantities within a line are prorated against that line's net maximum. Duplicate line selections, out-of-range quantities, and totals of zero are rejected. This is a calculation for a single draft, not a balance reservation; before activating issuance, reconcile cumulative posted credits with remaining quantity and amount and enforce this atomically.

The linkage is consistent with the distinction drawn by [ZDDV-1, Article 81](https://pisrs.si/Pis.web/pregledPredpisa?id=ZAKO4701) between an original invoice and a document that unambiguously amends it. This is not a compliance determination for issuing a correction. Posting, tax evidence, numbering, sending and coverage of other tax regimes remain separate release gates.
