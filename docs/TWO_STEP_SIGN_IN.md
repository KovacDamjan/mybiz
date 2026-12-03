# Owner two-step sign-in

Use HTTPS in the approved installation. Set `MYBIZ_TOTP_KEY` to a new 32-byte Base64 key before setting up two-step sign-in. Generate the key locally with `openssl rand -base64 32`; keep it in the server configuration and a separate protected recovery location, never in the repository. The application cannot reconstruct it from a database backup.

In MyBiz, go to **Varnost / Security**, enter the current password and add the displayed key as a time-based account in your authenticator (TOTP). Enter the fresh six-digit code to verify the setup. Save the ten recovery codes outside MyBiz when shown; this is the only time the app displays their values. Sign in again. At the sign-in screen use a current authenticator code or an unused recovery code when prompted. Keep the authenticator device clock synced.

To disable, reconfirm the password plus a fresh authenticator code or an unused recovery code. This invalidates old recovery codes and active sessions. Any subsequent setup creates a different seed and new codes. Recovery codes cannot replace the server encryption key. The recovery process for an owner who loses **both** authenticator and recovery codes is not provided as an unauthenticated bypass.

## Security scope

- Uses [TOTP RFC 6238](https://www.rfc-editor.org/rfc/rfc6238.html) and [HOTP RFC 4226](https://www.rfc-editor.org/rfc/rfc4226.html): six SHA-1 digits, 30-second steps, and one step of clock tolerance. A previously accepted step cannot be used again for an account, including the enrollment confirmation step. A password-only verification never creates an authenticated session for a protected account.
- The current and pending seeds are stored as AES-GCM ciphertext with per-record authentication bound to the account, using the separate server key. A valid 100-bit recovery code is consumed exactly once, and only its digest is held on the server. Missing key fails closed for protected sign-in. A key rotation/migration workflow is not part of this version.
- After five unsuccessful second-factor attempts with known credentials, sign-in for that factor is locked for five minutes. Enrollment is timed and limited to five incorrect confirmations per pending setup. This does not replace the remaining deployment controls for password-only rate limiting, network access and monitoring.
- Sessions are replaced at sign-in and invalidated on enabling or disabling the factor, including earlier sessions. An append-only audit stores the enable/disable event, not the secret or codes. Settings and business APIs remain protected by CSRF and organization authorization. The key and recovery values are never sent to an external QR or authenticator provider.
- The enrollment, replay, recovery, lock, revocation and disabling checks use only a disposable account and a freshly generated test key. The NAS has not been configured or verified.

See [backup recovery](BACKUP_RESTORE.md) for restoring the separate key before starting the application against the restored database.
