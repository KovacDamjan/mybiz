# Single-owner Synology deployment plan

Target: one MyBiz stack, one persistent PostgreSQL database and one owner on the Synology DS425+, managed with Portainer. Keep synthetic tests and restore rehearsals off the NAS; there is no second long-running stack there. This is a launch runbook, not approval to deploy and not evidence that the actual NAS has been tested.

## Prepare a reviewed release

1. Complete [release acceptance](ACCEPTANCE.md), including security, statutory invoice and tax checks, and document a successful [backup and disposable restore](BACKUP_RESTORE.md). Record the release commit and exact frontend/backend/PostgreSQL image digests so an upgrade can be rolled back. Verify the supported CPU platform, Docker/Portainer availability and capacity on the intended NAS when access is approved.
2. Use the reviewed Compose definition. [Portainer supports stack deployment from Git](https://docs.portainer.io/user/docker/stacks/add). Verify whether the intended endpoint can build the repository's relative contexts; [remote Docker endpoints have a documented build limitation](https://docs.portainer.io/faqs/known-issues/docker-compose-files-including-build-steps-fail). If builds are not supported, prepare exact images on an approved build host and use a registry or image transfer approved by the owner. Never silently follow a moving development branch or enable an automatic redeploy.
3. Enter unique, strong secrets in a private Portainer environment configuration, not in Git or a shared message. Configure the initial owner only for the first successful bootstrap, then remove the plaintext bootstrap values and recreate only the backend without deleting its volumes. Preserve the PostgreSQL password in the chosen secret store. Changing the environment variable alone does not rotate an existing PostgreSQL database password. Set and back up a separate `MYBIZ_TOTP_KEY` securely, then confirm owner enrollment and recovery following the [two-step sign-in guide](TWO_STEP_SIGN_IN.md).
4. Keep `MYBIZ_SECURE_COOKIE=true` and `MYBIZ_TEST_ISSUANCE=false`. Start the scheduled draft worker disabled until its behavior is approved. Production invoice issuance is the normal reviewed workflow; test issuance stays disabled. Automatic sending, external filing and banking are not enabled.

## Host configuration for the approved installation

- Use the persistent named PostgreSQL volume backed by the NAS data volume. All application attachments are in PostgreSQL; there is no separate application document volume in the current build. Store backup bundles and their off-device copy separately. With the packaged Portainer stack no service ports are published; DSM reaches the frontend on an internal Docker bridge.
- Configure a same-origin HTTPS [DSM reverse proxy](https://kb.synology.com/en-me/DSM/help/DSM/AdminCenter/system_login_portal_advanced), destination **HTTP 172.30.252.2:8080** for the [packaged configuration](PORTAINER_PACKAGE.md#namestitev-na-nas-po-predaji-končne-izdaje), or the explicitly selected non-overlapping internal ingress IP. Use a trusted certificate and restrict access to the intended private LAN or private remote network; do not open router ports automatically. Verify the configured proxy accepts the application's allowed 8 MiB attachments. Use the HTTPS URL for login and verify the actual network scope.
- Before importing real records, check login/logout, secure cookies, backups, sample attachment round-trip, health status, and access after an approved restart. Record the volume name and where backup copies are kept. Send the owner the tested private URL and a short operating checklist.

Use the documented [backup and recovery runbook](BACKUP_RESTORE.md) before an upgrade. No live restore, deletion, port opening or deployment is part of development verification.

## Preizkus paketa brez prevajanja na NAS-u

CI uporabi točno preizkušene slike za paket [Portainer](PORTAINER_PACKAGE.md).
Sestavi en stack z lokalnimi slikami, zunanjim trajnim volumnom in spletnim
vhodom prek notranjega Dockerjevega omrežja, brez objavljenih vrat. Za trajnost podatkov v ločenem CI preizkusu odstrani
in ponovno ustvari celoten stack brez začetnih prijavnih skrivnosti, nato
preveri prijavo prek zaupanja vrednega HTTPS, osnutek in izolirano obnovo.
Paket CI je označen izključno za preizkus; končna predaja zahteva vse
[pogoje za izdajo](NAS_RELEASE_CHECKLIST.md) in preveritev na lastnikovem NAS-u.

## Read-only production preflight

After the owner installs the approved four-service Synology stack, run the
Python 3 helper locally on the intended NAS using a Docker-authorized account:

    python3 scripts/check-production-stack.py CONFIRMED_MYBIZ_DB_CONTAINER \
      --db-digest sha256:VERIFIED_DB_DIGEST \
      --backend-digest sha256:VERIFIED_BACKEND_DIGEST \
      --frontend-digest sha256:VERIFIED_FRONTEND_DIGEST \
      --db-volume mybiz_data

Replace the three digest placeholders with the full verified manifest digests
(including sha256:), and confirm the actual persistent volume name. The
tool is read-only: it inspects the exact Compose project, checks image digests,
isolated network, local database listener, no published ports, the persistent
volume, cookie configuration, absence of synthetic-reset and bootstrap secrets,
MFA enrollment and recovery-code availability, and directory freshness.
It prints only PASS/FAIL results, not passwords, private keys or account data.
Do not enable production based on its exit status alone. Private HTTPS login
and logout, external network exposure, restart, encrypted off-device backup and
isolated recovery, business acceptance and legal checks remain manual gates.
