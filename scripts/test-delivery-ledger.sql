DO $$
BEGIN
    IF to_regclass('invoice_delivery_events') IS NULL THEN
        RAISE EXCEPTION 'Missing manual delivery ledger';
    END IF;
    IF EXISTS (SELECT 1 FROM invoice_delivery_events) THEN
        BEGIN
            UPDATE invoice_delivery_events SET evidence=evidence;
            RAISE EXCEPTION 'Manual delivery evidence must not be mutable';
        EXCEPTION WHEN check_violation THEN
            IF SQLERRM <> 'Invoice delivery evidence is append-only' THEN RAISE; END IF;
        END;
        BEGIN
            DELETE FROM invoice_delivery_events;
            RAISE EXCEPTION 'Manual delivery evidence must not be deletable';
        EXCEPTION WHEN check_violation THEN
            IF SQLERRM <> 'Invoice delivery evidence is append-only' THEN RAISE; END IF;
        END;
    END IF;
END;
$$;
