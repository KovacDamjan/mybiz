# UI

Slovenian default locale; English source identifiers and translation keys. Responsive desktop/tablet/mobile, accessible keyboard navigation, labels and contrast, dark/light themes. Configurable product name/logo. Navigation: overview, sales, partners, catalog, finances, assets, FURS, calendar, documents, reports, settings, admin. Dashboard separates revenue, cash, receivables and estimates. Draft invoice editor supports editable rows, reorder, catalog picker, manual lines, discounts and live totals; server is authoritative. Preview before issue with explicit confirmation. Display status and validation errors; never silently overwrite historical documents.

## Design and usability baseline

- Use a consistent responsive app shell, type scale, spacing rhythm, semantic colors and shared field/table/dialog patterns. Start with a clear dashboard and section navigation; only expose as active views that actually work. Prioritize a visible, consistent primary action and readable document and table layouts over decoration.
- The main workflows should be obvious without a manual: open the dashboard, find a partner or service, create an invoice draft from the catalog or manually, preview, confirm issue, retrieve a PDF and see status. Preserve edits and identify unsaved changes; keep drafts distinct from issued records.
- Use visible labels, inline field errors, a predictable keyboard tab order, visible focus, and status text rather than color alone. Handle empty/loading/error/success states and retry without clearing entered data. Destructive or irreversible actions state their effect before confirmation.
- Slovenian is the default; English remains complete. Use localized dates, currency and numeric display while preserving exact server values. Check translations for clipping, including at a narrow width, and maintain theme contrast.
- Check representative widths around 390, 768 and 1440 px, keyboard-only use, 200% zoom, and both themes. Main navigation and forms must not require horizontal scrolling; data tables may have a deliberately labeled scroll area if a stacked view is unsuitable. Record a browser check and a visual review of core screens before the release.

The toolbar offers device, light and dark appearance settings in both languages, including before sign-in. An explicit setting persists in the current browser and does not change other devices or any PDF or spreadsheet. The device setting follows system changes without reloading.
