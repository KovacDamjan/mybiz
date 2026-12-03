-- Run after the annual tax review smoke against its disposable database only.
BEGIN;
DO $$
DECLARE
    scope_id uuid;
BEGIN
    SELECT organization_id INTO STRICT scope_id
    FROM annual_tax_review_revisions
    WHERE tax_year=2025 AND revision=2 AND status='INPUTS_REVIEWED'
        AND inputs->>'accountingRevenue'='14400.01' AND inputs->>'adjustment'='-10.05';
    BEGIN
        UPDATE annual_tax_review_revisions SET status='DRAFT'
        WHERE organization_id=scope_id AND tax_year=2025 AND revision=2;
        RAISE EXCEPTION 'A reviewed revision was modified';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Annual tax review revisions are append-only' THEN RAISE; END IF;
    END;
    BEGIN
        DELETE FROM annual_tax_review_revisions WHERE organization_id=scope_id AND tax_year=2025 AND revision=1;
        RAISE EXCEPTION 'A draft revision was deleted';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Annual tax review revisions are append-only' THEN RAISE; END IF;
    END;
    IF (SELECT count(*) FROM annual_tax_review_revisions WHERE organization_id=scope_id AND tax_year=2025)<>3 THEN
        RAISE EXCEPTION 'Expected the entire tax review history';
    END IF;
END;
$$;
ROLLBACK;
