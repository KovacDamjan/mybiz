# Security

Threat model: stolen credentials, cross-tenant data access, invoice tampering, malicious uploads, data loss, compromised dependencies. HTTPS, secure HttpOnly SameSite sessions, CSRF, Argon2id or BCrypt, Owner TOTP, hashed recovery codes, second-factor attempt limits and session revocation are implemented; see [two-step sign-in](TWO_STEP_SIGN_IN.md). Password-stage throttling is implemented with generic responses and a short cooldown; actual NAS HTTPS/proxy and production verification remain open. No default production credentials. Server-side authorization on every endpoint/file, deny by default, tenant isolation tests. Upload size/type limits, safe filenames, no executable content; XML parser disables external entities. Secrets outside Git and logs; least privilege containers, non-root where possible, database not published. Audit immutable business events. Dependency and secret scanning; CI least privilege. Backups encrypted, offsite, restore tested. Verify GDPR and statutory retention before production. No direct automatic tax submission or payments by default.

## Password verification guard

MyBiz bounds concurrent password verification and the attempts admitted by the application, then temporarily slows repeated failures for any supplied, syntactically valid login name. Both known and unknown names are handled the same. A blocked request cannot extend the cooldown. A verified password clears that password-stage count; an incorrect second factor stays subject to its separate persistent MFA attempt control. This follows the defensive guidance in [OWASP Authentication](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html#login-throttling).

Only short-lived in-memory hashes of login names and counters are retained; headers such as X-Forwarded-For are not trusted or used. The limiter is local to one backend, not a distributed edge control. Restarting clears the password-stage state, not the database-backed MFA controls. A privileged operator should continue to keep the application behind HTTPS on the permitted private network. The browser shows a generic retry message that does not confirm whether the login name exists.

Tests use disposable accounts, verify the same outcomes for known and unknown names, validate the fixed cooldown and post-cooldown recovery, and exercise a locally trusted HTTPS connection with Secure, HttpOnly and SameSite=Strict session cookies. The Synology reverse-proxy path is not a part of that rehearsal.

## Production backup key separation

The optional [encrypted backup wrapper](BACKUP_RESTORE.md#production-backup-public-key-encryption)
uses a pinned public recovery certificate and streams encrypted CMS output
without creating a plaintext dump on the source NAS. It does not store a
recovery private key, send data off-host, or perform automatic deletion.
Recover with the original protected private key on an isolated trusted host.
An actual configured daily DSM task, encrypted off-device retrieval and
verified recovery are still required before production acceptance.
