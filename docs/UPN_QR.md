# UPN QR for domestic service invoices (internal proof)

MyBiz has an internal encoder and PDF vector proof, not a released payment-code feature. The application does not print payment QR codes on offers, previews, TEST invoices or booked samples; there is no download route, payment action or connection to a bank.

## Validated profile

- A frozen official-invoice representation for a domestic EUR service transfer, with its exact original positive amount, due date, payer and recipient fields, and an explicit `upn` block containing `reference`, `purposeCode` and `purpose`. Only Slovenian IBANs with a valid check digit, SI00 references and the service purpose code SCVE are in scope. The input requires an integer snapshot version, a textual exact-cent total and exactly the three approved UPN fields. It rejects competing fields or implicit conversions. The validated payment remains unchanged even if the input object is subsequently edited. These format checks do not prove account ownership or approve a reference for use.
- QR version 15, binary byte data, ECC M, ISO-8859-2, ECI 4, LF after each field including the three-digit field-length sum, no padding, and a four-module quiet zone at the documented module size. Invalid or unrepresentable fields (including names over the spec's limit) are rejected instead of truncated or transliterated.
- No alteration to already locked invoices. The current booking schema does not yet write the explicit payment block. It must come from the approved booking transaction, not editable current company settings or a reference invented while rendering.

## Evidence and gate

`UpnQrTest` verifies an exact independently constructed payload, the encoded byte stream, ECI, dimensions, error correction, PDF decoding at 300 and 600 dpi, important invalid inputs, and absence of an embedded code in TEST, offer and booked-sample output. The fixture uses a fictitious bank code and the PDF exists only inside the test.
In a separate complete **invoice-layout proof**, the payment panel follows the
invoice content and stays together if the document spans pages. Recipient, IBAN,
reference, exact amount, purpose and due date are formatted from the same
validated object that is encoded. The test extracts the printed fields in both
languages and decodes each rasterized proof at 300 and 600 dpi. At 600 dpi
the test measures ten pixels per module from the rendered finder patterns
and checks the white quiet band and every module center before accepting the
synthetic layout. The vector square is also checked at its exact 102-point
size, allowing only edge rounding in the raster check. It uses the actual-size module geometry from [ZBS §5.1](https://www.zbs-giz.si/wp-content/uploads/2021/10/EN_Tehnicni_standard_UPN_QR.pdf#page=8);
these software raster checks are not a physical print or bank-reader test.
This proof accepts
only the fictitious fixture IBAN, carries a do-not-pay warning and has no API,
preview/download route or payment side effects. Early raster trials at 144/150 dpi did not decode reliably in the test reader. Before release, verify both on-screen and actual-size print behavior with representative bank readers, including the final invoice layout, using authorized non-live test data. Review current no-form guidance, validate the actual beneficiary account and exact registered name and approved SI00 reference scheme, and verify that the human-readable payment instructions match the encoded values. Do not send funds or infer acceptance from a decoder or a checksum.

## Practical reader check for the release candidate

Use an authorized non-live bank fixture for this check. Keep the fixture
separate from the hard-coded fictitious IBAN used in CI; an app rejecting
that fictitious bank code does not establish an optical decoding failure.
Do not create, send, or confirm a payment. If there is no approved fixture
or reader available, leave this gate open.

1. Record the exact release commit and final PDF checksum. Verify that both
   the readable panel and QR are populated from the captured payment block,
   including after the organization's payment settings change.
2. Use the same PDF for actual-size print (100%, no fit-to-page), screen
   scan, and original PDF or image import where supported. Keep any
   144/150 dpi raster check labeled separately as a lab result.
3. At the reader's pre-confirmation screen compare recipient, IBAN,
   amount, reference, purpose and due date against the captured values.
   Leave the flow without submitting or saving a payment. Record the
   reader/app version, reading medium, any transformations and the result
   of each field check, without storing customer or bank credentials.
4. Distinguish optical decoding, bank validation and field mismatches.
   Only close the relevant acceptance checks when the observed results
   support them; keep the fictional PDF and test artifacts non-production.

[OTP](https://www.otpbanka.si/bnk-pomoc-mbn) documents camera scan and
image/PDF import; [NLB](https://www.nlb.si/osebno/pomoc-in-orodja/nlb-klik)
documents QR image import and reviewing a payment before confirming it.
These are possible test readers, not a choice of the owner's bank.

Sources: [ZBS technical standard, §5](https://www.zbs-giz.si/wp-content/uploads/2021/10/EN_Tehnicni_standard_UPN_QR.pdf#page=8); [ZBS programmer instructions](https://www.zbs-giz.si/wp-content/uploads/2023/01/Navodila-za-programerje-UPN-QR-registriranih-izdajateljev.zip), §4; [ZBS rules for references](https://www.zbs-giz.si/wp-content/uploads/2023/12/Pravila-za-oblikovanje-in-uporabo-standardiziranih-referenc-pri-opravljanju-placilnih-storitev-verzija-1.4.pdf#page=5); [ZBS guidance on verification and invoices without an attached form](https://www.zbs-giz.si/banke-in-hranilnice-s-1-1-2023-ukinjajo-storitev-brezplacnega-preverjanja-pravilnosti-qr-kode-na-obrazcu-upnqr/).
