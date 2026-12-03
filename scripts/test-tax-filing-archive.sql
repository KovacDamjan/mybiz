-- Run after the archive smoke checks against its disposable database only.
BEGIN;
DO $$
DECLARE
    scope_id uuid;
    record_id uuid;
BEGIN
    SELECT a.organization_id,a.id INTO STRICT scope_id,record_id
    FROM tax_filing_archive a JOIN tax_filing_archive_invalidations i
      ON (i.organization_id,i.tax_year,i.filing_id)=(a.organization_id,a.tax_year,a.id)
    WHERE a.tax_year=2025 AND a.edp_reference='EDP-SAMPLE-13'
      AND i.reason='Synthetic invalid entry' AND a.review_revision=2;
    BEGIN
        UPDATE tax_filing_archive SET note='Wrong' WHERE organization_id=scope_id AND tax_year=2025 AND id=record_id;
        RAISE EXCEPTION 'Archive entry is mutable';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Annual tax review revisions are append-only' THEN RAISE; END IF;
    END;
    BEGIN
        DELETE FROM tax_filing_archive_files WHERE organization_id=scope_id AND tax_year=2025 AND filing_id=record_id AND slot='RECEIPT';
        RAISE EXCEPTION 'Archived receipt is deletable';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Annual tax review revisions are append-only' THEN RAISE; END IF;
    END;
    BEGIN
        DELETE FROM tax_filing_archive_invalidations WHERE organization_id=scope_id AND tax_year=2025 AND filing_id=record_id;
        RAISE EXCEPTION 'Archive invalidation is deletable';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Annual tax review revisions are append-only' THEN RAISE; END IF;
    END;
    IF (SELECT count(*) FROM tax_filing_archive_files WHERE organization_id=scope_id AND tax_year=2025 AND filing_id=record_id)<>2 THEN
        RAISE EXCEPTION 'Both archived files must remain available';
    END IF;
END;
$$;
ROLLBACK;
