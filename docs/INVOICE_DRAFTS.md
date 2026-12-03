# Invoice drafts

Drafts are for domestic Slovenian customer profiles and EUR only. Owners can create and edit them; organization members can read them. New drafts take the invoice date from Europe/Ljubljana and suggest the due date from the customer's payment terms. Manual lines and catalog lines can be edited, removed and reordered. Catalog selection copies the description, price, unit and discount; a line edit does not write back to the catalog. Existing drafts keep those values when catalog values change. Two browser tabs cannot silently overwrite the same saved version.

The server rounds each discounted line to two decimals (half up), sums the rounded amounts and rounds after the optional document discount. The preview uses the same calculation with integer arithmetic. Drafts have no invoice number. Issuance, tax treatment, PDF, UPN QR and delivery remain disabled pending implementation and compliance review.

CI runs the Java rounding tests during the backend image build and an authenticated smoke test through the Compose reverse proxy. The smoke test uses synthetic disposable records and checks CSRF, stored totals, line reordering, stale-write rejection and organization access.
