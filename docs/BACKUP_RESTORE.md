# MyBiz backup and recovery rehearsal

The PostgreSQL 17 database contains the business data and all current attachments, including expense files, filed-return copies and XML receipts. The scripts use one consistent database snapshot, not a copy of a running PostgreSQL data directory. See the [PostgreSQL backup](https://www.postgresql.org/docs/17/app-pgdump.html) and [restore](https://www.postgresql.org/docs/17/app-pgrestore.html) manuals.

## Production backup: public-key encryption

The production-oriented wrapper streams one compressed PostgreSQL custom dump
directly through OpenSSL CMS authenticated AES-256-GCM encryption with a
3072-bit RSA recovery certificate (OAEP, SHA-256). The NAS needs only the public
certificate and its independently verified fingerprint, **not the private key**.
It publishes a new bundle atomically only after both dump and encryption finish.
The existing unencrypted wrapper below remains for disposable rehearsals.

1. On a trusted recovery workstation with OpenSSL 3 and protected storage,
   create a dedicated certificate and encrypted private key. Do not copy the
   private key or its passphrase to the NAS or Git:

   ```sh
   umask 077
   openssl req -x509 -newkey rsa:3072 -days 3650 \
       -subj "/CN=MyBiz Backup Recovery" \
       -keyout mybiz-recovery-key.pem -out mybiz-recovery-cert.pem
   openssl x509 -in mybiz-recovery-cert.pem -outform DER -out mybiz-recovery-cert.der
   openssl dgst -sha256 mybiz-recovery-cert.der
   ```

   OpenSSL prompts for the private-key encryption passphrase. Store the key,
   passphrase, certificate and the independently recorded lowercase SHA-256
   fingerprint separately in protected recovery storage. Keep old recovery keys
   until their last backup expires; create and rehearse a new key before the
   certificate expires. This is a dedicated recovery certificate, not the DSM TLS certificate.
2. Transfer **only** the public PEM certificate to the protected NAS
   configuration folder. Check that the NAS has Bash and OpenSSL 3 with CMS
   AES-GCM support. Do not fall back to an unencrypted dump if the tool or
   encryption fails. Keep the script checkout, certificate and fingerprint
   configuration writable only by a trusted administrator.
3. Identify the Compose DB container name/ID from the intended single MyBiz
   stack (never select the first PostgreSQL container on a shared NAS).
   Run the wrapper before enabling a schedule:

   ```sh
   MYBIZ_BACKUP_RELEASE=1.0.0-rc.24 bash scripts/backup-encrypted.sh \
       CONFIRMED_MYBIZ_DB_CONTAINER /volume1/mybiz-backups \
       /volume1/mybiz-recovery/mybiz-recovery-cert.pem VERIFIED_CERT_SHA256
   ```

   Use the actual installed release instead of the example label.
   Replace the uppercase placeholders and paths with confirmed values.
   The bundle contains only encrypted `mybiz.dump.cms`, its SHA-256 file,
   and non-secret metadata. The archive is not staged as plaintext on the NAS.
   The public-key-only writer cannot inspect the decrypted archive; the isolated
   recovery rehearsal is mandatory before relying on this setup.
4. After the first successful encrypted recovery test, create a daily
   Synology DSM Task Scheduler user-defined task running the exact same
   command with absolute script paths under an operator authorized for the
   local Docker socket and the private backup directory. Schedule once per day;
   avoid simultaneous invocations and require failure notification. Use DSM
   Hyper Backup or another explicitly configured protected destination to copy
   each complete, encrypted bundle off the NAS; verify retrieval from that
   destination. The script does not upload, rotate or delete old bundles.
   Define and supervise retention separately; watch free disk space.
5. On the recovery workstation, with the original certificate and protected
   private key, select the exact trusted bundle and matching local DB image:

   ```sh
   bash scripts/verify-encrypted-restore.sh /private/path/to/encrypted-bundle \
       mybiz-recovery-cert.pem mybiz-recovery-key.pem \
       --image VERIFIED_LOCAL_DB_IMAGE_ID
   ```

   The wrapper checks the ciphertext checksum and certificate fingerprint,
   rejects a failed authenticated decryption, and invokes the isolated
   PostgreSQL verifier. It never restores into an existing database. Set
   TMPDIR to protected, preferably encrypted, local storage with sufficient
   space: decrypted bytes exist briefly there and are removed on exit, not
   guaranteed securely erased after a crash. Only restore trusted bundles;
   public-key encryption protects confidentiality and ciphertext integrity,
   but does not authenticate who created a backup. The unkeyed outer checksum
   is not a signature. Keep the original application MFA key and release
   manifest separately, as described below.

CI includes populated live-issued PDF recovery, wrong-key rejection, and
ciphertext modification with a recomputed outer checksum. The verifier
checks the V33 immutable-original guards, presence, source and restored PDF
hashes, and rejects a live issued record without its original. These are
automated disposable checks, not confirmation of the owner's NAS task or
offsite recovery.

## Produce a backup

From the checkout for the deployed version, using a local Docker context that you have verified is the intended host:

```sh
docker context show
docker ps --filter label=com.docker.compose.service=db --format '{{.ID}} {{.Names}}'
sh scripts/backup-database.sh <mybiz-db-container-id> <private-backup-directory>
```

Choose the exact MyBiz DB ID shown in **the intended stack** in Portainer. The script confirms a MyBiz PostgreSQL 17 schema, makes a compressed archive without cluster roles or privileges, checks that the archive can be listed, and publishes it as a new directory. Its output path contains:
- `mybiz.dump`: the private archive, including attachment bytes and password hashes.
- `mybiz.dump.sha256`: checksum of the dump.
- `metadata.txt`: date in UTC, PostgreSQL major version and an optional `MYBIZ_BACKUP_RELEASE` label. Set this label to the deployed commit or release. It is not a secret.

This legacy rehearsal backup is readable only by the operator by default, but **not encrypted by this wrapper**; use the encrypted production wrapper above. Use a protected storage location, an encrypted off-device copy, and a reviewed retention policy. Copy all three files together. SHA-256 detects corruption; it does not authenticate a backup supplied by an untrusted source. Keep the approved configuration, image digests, secrets (including the original `MYBIZ_TOTP_KEY` if enabled) and TLS recovery materials separately; they are not included. Do not copy real data to GitHub or public storage. Automating rotation/scheduling on the real host is a separate approved deployment step.

## Rehearse a restore safely

Run outside the NAS on a trusted Docker host. For release verification, use
the exact database image from the matching release manifest, already loaded
on that host. For example, pass the trusted GHCR reference including its
`@sha256:…` digest, or the exact local image ID:

```sh
sh scripts/verify-restore.sh <trusted-backup-directory> --image <verified-db-image-pin>
```

Without `--image`, the generic rehearsal uses the locally available
`postgres:17-alpine`. That is not evidence that the exact release image was
tested. Both paths resolve an immutable local image ID, refuse to pull and
check the server's PostgreSQL major before streaming the archive.

These scripts refuse remote Docker contexts to avoid streaming confidential data off-host. The restore check also refuses a damaged archive before using Docker. It creates its own temporary PostgreSQL 17 container with no network, published ports, host-mounted storage or NAS secrets, restores into its fresh database and then removes it and its temporary volume. It has **no option to restore into an existing database**. Use only a dump you trust: PostgreSQL restores database definitions, not only plain records. Returned summaries include schema history and counters, and the check recomputes the original bytes' SHA-256 for every expense and tax attachment. A live app is not started in the isolated container.

The CI rehearsal takes a backup of the disposable synthetic dataset, compares source and restored schema/ledger summaries, checks nonempty archives, exact attachment digests and intact encrypted owner-factor state, and demonstrates that a corrupted archive is rejected. This is evidence for the development setup, not an actual Synology recovery. The rehearsed restore compares the exact yearly invoicing target rows, including revision and blank-versus-zero. The verifier checks the organization/year key when migration V28 is present, and still accepts earlier schema backups subject to their own existing guards.

The annual FURS dossier is checked as a unit: saved review revisions, local
filing records, invalidations, and each archived file's slot, name, format,
checksum and audit metadata. File bytes are verified against their recorded
checksum but never printed. A restored database is rejected if the expected
append-only guard is missing or disabled on any of the four tax tables. A
matching database restore does not validate any filing with eDavki.

## Portainer rollback check (disposable Docker only)

The one-stack check deliberately fails a candidate service after a simulated
schema/data change on a **separate** candidate volume. It restores the
checksum-verified, release-matched backup to a second fresh volume, verifies
database summaries, then starts the exact known-good images. The health
check, HTTPS owner sign-in and the exact saved draft must work on the fresh
volume. The original volume is reopened separately to prove it is unchanged.
This rehearsal uses one known-good build and an injected failure, not two
different released versions or an actual Synology migration. No live
restore or downgrade is automated.

## Actual recovery or rollback (deliberately not automated)

1. Stop MyBiz writes and retain the original data volume untouched. Record the current and target release, image digests and database version. Keep and verify a recovery-point backup. Restore a PostgreSQL backup to a **new empty volume** using the compatible major version, not over the failing original.
2. Recover archived secrets/TLS materials from their separate protected store. Restore outside the NAS first; compare counts, log in with the existing owner, open representative business documents, and confirm the exact attachment digests. Do not start a build against the only copy of a restored database if it could migrate the schema irreversibly.
3. Only after owner review, point the one approved Portainer stack at the replacement volume and matching images. Recheck login, secure cookies, document download and reboot persistence. Retain the previous volume and reviewed backup until recovery is accepted. Do not run `docker compose down -v` on the real stack.
4. Rolling back application code after a schema upgrade is not assumed to be safe. Use the reviewed previous image **and its compatible database snapshot** unless the migration was separately validated as backwards-compatible. This can lose records created after that recovery point; obtain explicit approval before switching or discarding data.

The booked-PDF rehearsal has a separate append-only sample table. The
verification report compares the language, frozen snapshot fingerprint, file
name and generated SHA-256 for each stored sample. In CI, a Java test renders
two PDFs from a booked synthetic invoice and rolls the entire transaction
back. The same generated bytes are then copied into a dedicated scratch
database, dumped and restored into another scratch database, and compared
byte-for-byte in both languages. These are sample-only records, not legal
originals. The app database must still have no booked fixtures or sample PDF
rows after the test.


The synthetic invoice restore also verifies that the organization's annual
counter agrees with the last booked number. In a rollback-only transaction on
the restored copy, retrying the original review returns the same number without
changing the snapshot, even after the profile names change. Booking a second
synthetic draft uses the next number. The check rejects a counter that is
ahead of its ledger or has no matching invoices; it never resets a counter.

A valid backup may still predate documents already delivered. Do not resume
numbering from an older recovery point until you reconcile it against the most
recent issued originals and their numbers outside that backup. A matching
counter and ledger inside one older backup cannot identify newer documents.


### Authenticator recovery check

The disposable package rollback rehearsal enables a synthetic owner’s second
factor before backup. The restored copy rejects password-only access and
rejects the original authenticator code when the app is started with a
different encryption key. With the original `MYBIZ_TOTP_KEY` back in place,
the original authenticator opens the restored copy over HTTPS, verifies
protected records, and leaves all recovery codes unused. The protected archive
check reopens both an original UTF-8 synthetic receipt and a BOM-marked UTF-16
synthetic return copy, checking their unchanged bytes through HTTPS and denial
without authentication. The TLS probe also confirms that logout revokes
access to both files with the same prior session, without a redirect or an
attachment response. The original source copy remains usable; no recovery
codes, seeds or session cookies enter the package. The 2027 official XML
route stays unavailable in this rehearsal.

For a real recovery, keep the same `MYBIZ_TOTP_KEY` in separately protected
configuration. Do not generate a new key just because this is a fresh
installation or a newly restored volume.

### In-place V27 backend upgrade rehearsal

The private loopback CI upgrade starts the exact backend source from before
V28 using its own image, writes synthetic records through the HTTPS app, then
replaces that backend with the current image. Both launches use the same
isolated PostgreSQL volume and current proxy, with no exposed application
ports, no bootstrap credentials on restart and no NAS connection. The test
checks the former absence of the annual target table, the applied V28
migration, and the same authenticated draft, annual review history and exact
protected archive bytes after startup. It then verifies that the new target
can be saved and reopened. This covers one representative application
upgrade; it is not evidence that an actual Synology has been upgraded.
