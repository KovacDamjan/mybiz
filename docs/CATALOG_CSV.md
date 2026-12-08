# Service catalog CSV

In the service catalog, open **CSV import and export**. Download the template, fill it with new service codes, select the file and check it. The preview identifies the record with an issue (header is record 1; quoted multiline descriptions are a single record). No service is written until the owner clicks **Import new services** with a clean preview. Codes that already exist in the organization are rejected, including archived services. One error rejects the whole batch. If a catalog lookup changes after preview or another request adds the same code, check the file again. Each inserted service starts its ordinary price history; quotes and invoices are not modified.

Format: UTF-8 (optional BOM), comma separator, CRLF or LF, CSV double-quoting with doubled embedded quotes. Columns in exactly this order:

`code,name,description,category,unit,price_eur,discount_pct,active`

- Code and name are required. Code uniqueness follows the current case-sensitive catalog rule.
- The category is optional; when present it is the exact current category name. The unit is a required current symbol. The file does not create categories or units.
- Use a decimal point, up to 4 decimal places in the EUR price and 2 in the discount; use `true` or `false` for active. The original discount range of 0–100 applies. Descriptions can contain commas, quotes and line breaks.
- The limit is 500 services and 512 KiB per file. Exports include active and archived services. An oversize export is reported rather than silently truncated.
- Catalog export writes potentially formula-like text as text using a leading apostrophe, and doubles an original leading apostrophe for reversible transfer. The app removes one such escape on import. Do not have a spreadsheet evaluate or reformulate CSV cells before reusing them; import codes as text to preserve leading zeroes. A CSV export is not a full database backup and does not contain price history or legal documents.

The same-organization owner performs check and commit; authenticated readers can export. The preview binds the exact file and the resolved unit/category IDs. Commit revalidates the file under a transaction. No existing product is overwritten and concurrent duplicate attempts cannot create copies. CSRF, organization access, bounded invalid inputs, quoting, escaped text, exact prices, changed and concurrent previews, and the bilingual mobile file workflow are covered by the smoke suite.

The exported format and template also include a final `vat_rate_code` column. Leave it empty for no service default or use a built-in code: `STANDARD_22`, `REDUCED_9_5`, `SUPER_REDUCED_5` or `SMALL_BUSINESS_EXEMPT`. The previous eight-column format can still be imported. Choosing a service's default does not establish a seller exemption or eligibility for a reduced rate. An invoice's final prices and VAT treatment are saved independently of its source service.
