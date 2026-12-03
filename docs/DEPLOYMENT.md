# Deployment plan

Target Synology DS425+ / Docker Compose / Portainer, directory /volume1/docker/mybiz. Development on macOS and CI. Same-origin HTTPS reverse proxy; no external DB port. Prefer private network/Tailscale initially. Persistent database and document volumes; environment-specific secrets outside Git. Backup daily with consistent database and document snapshot, encrypted offsite copy; proposed 30 daily, 12 monthly, 10 annual backups subject to retention review. Test restore before use. Health checks, bounded logs, documented migration and rollback procedure. No live deployment yet. Verify available NAS resources and compatible image architectures.

## Single-owner installation

Plan one MyBiz installation on the NAS, one PostgreSQL database and one owner login. Keep staging/test containers off the NAS; build and validate changes in CI or on a disposable development machine with synthetic data. Preserve organization scoping in code without requiring the owner to set up or administer multiple tenants. The database is not published to the LAN. Use an authenticated HTTPS entry point and private network access initially rather than exposing the app publicly.

Before introducing real business data: verify image compatibility and resource headroom on the DS425+, test login, import, startup after reboot, an actual backup/restore, and document the update and rollback commands for this single installation. Use a disposable restore outside the NAS rather than keeping a second permanent stack. Deploy to the NAS only after the owner approves the installation.
