# Local archive of filed returns and digital receipts

Open **FURS → Arhiv oddanih obračunov** for the selected year. Record the date of the filing, its EDP reference, and whether it is an original or a correction. Optionally link the current working review revision. A known previous filing can be linked when recording a correction from its detail view. A correction can also be recorded without a predecessor if that document is not in MyBiz.

- Archive the PDF or XML copy of the filed return and the original XML digital receipt as separate files. The [eDavki form help](https://edavki.durs.si/EdavkiPortal/PersonalPortal/Pages/Help/sl/Documents_Edit.htm) describes how to save the receipt from a filed document.
- Both slots accept up to 8 MiB each. Preserve the exact bytes with a SHA-256 integrity check; sanitize the download name. XML/PDF headers are checked only as format hints. BOM-marked UTF-16 receipts retain their original byte order; an unmarked UTF-16 opener is not treated as UTF-8. Files are not parsed, rendered inline or exchanged with eDavki. MyBiz does not check authenticity, signatures, filing validity or acceptance status.
- An authorized organization member can retrieve the downloads. Owners can record and upload. Incorrect local entries can be flagged with a reason, without deleting their history or files and without changing anything in eDavki. After flagging an incorrect record, its EDP reference may be recorded again with corrected local metadata.
- Database backups must include attachment data. The internal reverse proxy permits the upload size on this route. Any external proxy used for the single Synology installation must accommodate it too.
- Uses the same local-only rule as [annual FURS reporting](ANNUAL_FURS.md): this is not eDavki submission or export generation.

Acceptance includes exact XML byte preservation (UTF-8 BOM and both BOM-marked UTF-16 byte orders), file size and slot constraints, checksums, account and year isolation, attachment-only response headers, retry protection, corrections, invalidation with retention, and bilingual mobile upload/download.
