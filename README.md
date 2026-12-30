# MyBiz

Private, self-hosted business management application for Slovenian sole proprietors. Initial target: part-time sole proprietor using flat-rate expenses, EUR and bank transfers. Slovenian UI; English source code; localization-ready.

Status: production invoicing workflow for supported domestic EUR bank-transfer invoices. See the [release checklist](docs/ACCEPTANCE.md) for verified features and remaining scope, including the official DDD-DDD XML export. Releases must pass CI before being published.

## Documentation
- [Requirements](docs/SRS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Database](docs/DATABASE.md)
- [Security](docs/SECURITY.md)
- [Tax rules](docs/TAX_RULES.md)
- [Roadmap](docs/ROADMAP.md)
- [UI guidelines](docs/UI_GUIDELINES.md)
- [Single-stack Synology/Portainer deployment](docs/DEPLOYMENT.md)
- [Backup and isolated recovery test](docs/BACKUP_RESTORE.md)
- [Invoice drafts](docs/INVOICE_DRAFTS.md)

Development: feature branches into develop; reviewed releases into main. No production data or secrets in Git.
