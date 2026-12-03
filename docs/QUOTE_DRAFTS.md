# Quote drafts
Open **Ponudbe / Quotes** under Sales. Choose an active Slovenian customer, enter the quote date and validity end, and add manual or catalog lines. The default end is 30 days after the quote date; you can change it. Saved versions retain a copy of the line text, units, prices and discounts. Both line and document totals use the same rounding as invoice drafts.

**Ustvari osnutek računa / Create invoice draft** is available on a saved, unchanged quote. The quote must be valid today (inclusive), have a positive total and still have an active customer. Conversion copies the saved amounts, descriptions and notes to an editable invoice draft dated today in Europe/Ljubljana, uses the customer's current payment terms, and leaves the service date blank. The quote becomes read-only and links to the draft. Repeated or concurrent requests for the same quote version return the same draft. Later edits to the invoice draft do not change the quote. Conversion does not issue, send or allocate a document number.

Covered by authenticated API smoke tests and a 390px browser workflow. Quote PDF, delivery and linked corrections are tracked separately.
