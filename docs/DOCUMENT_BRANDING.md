# Document branding

In **Videz dokumentov / Document appearance**, an owner can set or remove a
company logo. Use a PNG (transparent background is supported) or JPEG, at most
1 MiB and 1024 × 1024 pixels. The server decodes the image within those limits,
preserves its aspect ratio, and stores newly encoded PNG pixels at up to
512 × 192 pixels. The original upload, filename, and its metadata are not saved.
SVG, remote images and image URLs are not supported.

The logo appears on the first PDF page. Its version is captured when a quote
version is saved or an invoice is issued. Changing or removing the current
logo does not alter an existing saved version, including documents created
before this feature. The application stores only the latest editable quote
version; branding does not add quote version history. New document branding
does not enable live issuance or sending.

Database backups include the active selection and all retained logo versions;
removing the current logo does not erase historical branding. The restore check
compares logo digests and recorded document references without printing images.
