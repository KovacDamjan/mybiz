-- Run after authenticated asset smoke, only against the disposable internal DB.
BEGIN;
DO $$
DECLARE
    scope_id uuid;
    record_id uuid;
BEGIN
    SELECT organization_id,id INTO STRICT scope_id,record_id FROM fixed_asset_summary
        WHERE description='Smoke workstation' AND status='VOIDED' AND version=4 AND total_cost=1070.31;
    BEGIN
        UPDATE fixed_assets SET description='Damaged' WHERE organization_id=scope_id AND id=record_id;
        RAISE EXCEPTION 'Asset row was mutable';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Fixed asset register history is append-only' THEN RAISE; END IF;
    END;
    BEGIN
        DELETE FROM fixed_asset_movements WHERE organization_id=scope_id AND asset_id=record_id AND sequence=2;
        RAISE EXCEPTION 'Asset movement was deletable';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Fixed asset register history is append-only' THEN RAISE; END IF;
    END;
    IF (SELECT count(*) FROM fixed_asset_movements WHERE organization_id=scope_id AND asset_id=record_id)<>4 THEN
        RAISE EXCEPTION 'Expected the entire asset history';
    END IF;
END;
$$;
ROLLBACK;
