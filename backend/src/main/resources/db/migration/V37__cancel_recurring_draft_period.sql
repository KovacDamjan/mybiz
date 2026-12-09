ALTER TABLE recurring_invoice_runs
    ALTER COLUMN draft_id DROP NOT NULL,
    ADD COLUMN cancelled_at timestamptz,
    ADD CONSTRAINT recurring_run_single_state CHECK ((draft_id IS NULL) = (cancelled_at IS NOT NULL));

CREATE OR REPLACE FUNCTION protect_recurring_run_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.draft_id IS NOT NULL AND NEW.draft_id IS NULL
            AND OLD.cancelled_at IS NULL AND NEW.cancelled_at IS NOT NULL
            AND ROW(NEW.organization_id,NEW.contract_id,NEW.period_on,NEW.template_version,NEW.created_at)
                IS NOT DISTINCT FROM ROW(OLD.organization_id,OLD.contract_id,OLD.period_on,OLD.template_version,OLD.created_at)
            AND NOT EXISTS (SELECT 1 FROM official_invoices WHERE organization_id=OLD.organization_id AND draft_id=OLD.draft_id)
            AND NOT EXISTS (SELECT 1 FROM test_invoice_issuances WHERE organization_id=OLD.organization_id AND draft_id=OLD.draft_id)
        THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'Recurring draft history is immutable' USING ERRCODE='23514';
END;
$$;
