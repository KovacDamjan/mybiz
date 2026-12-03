# Isolated invoice-email rehearsal

This is a development check, not an email feature in the app. No mail client, remote SMTP host, credentials, send route, outbox, or SMTP port is shipped or enabled. The application code can only compose a test MIME message addressed to the fixed reserved recipient `mybiz-rehearsal@recipient.invalid`. The English and Slovenian drafts say the attached TEST invoice is not payable.

The CI rehearsal calls the authenticated TEST invoice PDF download in both languages on the disposable app, then packages those exact bytes. An independent MIME parser verifies headers, filename, content type, locales and attachment equality before and after the message is received by a loopback-only SMTP sink. It uses no business data and does not use a mailbox, DNS recipient resolution, SMTP forwarding or an external provider.

The local sink exercises acceptance, rejection before DATA, and a response timeout after the message body. The last case is **unconfirmed**, not a failed send to retry. The fixture accepts at most one attempt and keeps captures in memory. A successful SMTP response in this test means the local process accepted data, not that a person received the invoice or that a delivery-evidence record exists. The rehearsal never creates a delivery record.

Real SMTP requires separately authorized configuration, recipient and sender review, authenticated encrypted transport with verified server identity, durable attempt/deduplication handling, real-release approval, and explicit sending authorization. These are not enabled by this proof.

References: [RFC 2045, MIME](https://www.rfc-editor.org/rfc/rfc2045), [RFC 2047, encoded headers](https://www.rfc-editor.org/rfc/rfc2047), [RFC 5321, SMTP](https://www.rfc-editor.org/rfc/rfc5321), [IANA special-use domains](https://www.iana.org/assignments/special-use-domain-names).
