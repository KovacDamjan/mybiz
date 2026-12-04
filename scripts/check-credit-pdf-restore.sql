-- Byte-for-byte output for comparison inside a private CI scratch directory.
-- Do not run against production or print the companion byte report.
DO $check$
DECLARE
    sample record;
    original record;
    credit record;
    probe uuid:=gen_random_uuid();
    credited_qty numeric:=0;
    credited_value numeric:=0;
    expected_remaining numeric[]:=ARRAY[0.77,0.00];
    credit_index integer:=0;
    chosen jsonb;
BEGIN
    IF current_database() NOT IN ('mybiz_credit_rehearsal','mybiz_credit_restored')
       OR to_regclass('public.flyway_schema_history') IS NOT NULL
       OR to_regclass('public.official_invoices') IS NOT NULL THEN
        RAISE EXCEPTION 'Isolated credit rehearsal database required';
    END IF;
    IF (SELECT count(*) FROM credit_rehearsal.sample_originals) <> 1
       OR (SELECT count(*) FROM credit_rehearsal.sample_credit_pairs) <> 2
       OR NOT EXISTS (
           SELECT 1 FROM credit_rehearsal.sample_credit_pairs c
           JOIN credit_rehearsal.posted p USING (org,request,source)
           GROUP BY c.org,c.source
           HAVING array_agg(p.amount ORDER BY p.amount)=ARRAY[0.77,0.78]::numeric[]
       ) THEN
        RAISE EXCEPTION 'Expected the isolated Java fixture: one invoice and both exact half-credits';
    END IF;
    IF EXISTS (
        SELECT 1 FROM credit_rehearsal.sample_credit_pairs c
        LEFT JOIN credit_rehearsal.posted p USING (org,request,source)
        LEFT JOIN credit_rehearsal.sample_originals o USING (org,source)
        WHERE p.request IS NULL OR o.source IS NULL
           OR c.credit_snapshot_hash IS DISTINCT FROM sha256(convert_to(p.snapshot::text,'UTF8'))
           OR encode(c.credit_snapshot_hash,'hex') IS DISTINCT FROM p.review
           OR c.original_hash IS DISTINCT FROM o.snapshot_hash
           OR o.snapshot_hash IS DISTINCT FROM sha256(convert_to(o.invoice_snapshot,'UTF8'))
           OR c.sl_hash IS DISTINCT FROM sha256(c.sl) OR c.en_hash IS DISTINCT FROM sha256(c.en)
           OR o.sl_hash IS DISTINCT FROM sha256(o.sl) OR o.en_hash IS DISTINCT FROM sha256(o.en)
           OR c.sl=c.en OR o.sl=o.en OR c.sl=o.sl OR c.en=o.en
           OR EXISTS (SELECT 1 FROM credit_rehearsal.receipt_allocations a
                      WHERE (a.org,a.source)=(c.org,c.source))
    ) THEN
        RAISE EXCEPTION 'Restored sample links, hashes, distinct languages or cash isolation invalid';
    END IF;
    SELECT i.org,i.id,i.reference,i.amount,l.quantity,l.net,o.invoice_snapshot::jsonb AS snapshot
        INTO STRICT original
        FROM credit_rehearsal.sample_originals o JOIN credit_rehearsal.invoices i ON (i.org,i.id)=(o.org,o.source)
        JOIN credit_rehearsal.invoice_lines l ON (l.org,l.source)=(o.org,o.source);
    IF original.snapshot->>'mode' IS DISTINCT FROM 'OFFICIAL'
       OR jsonb_array_length(original.snapshot->'lines') IS DISTINCT FROM 1
       OR (original.snapshot->>'total')::numeric IS DISTINCT FROM original.amount
       OR (original.snapshot#>>'{lines,0,quantity}')::numeric IS DISTINCT FROM original.quantity
       OR (original.snapshot#>>'{lines,0,amount}')::numeric IS DISTINCT FROM original.net
       OR original.net IS DISTINCT FROM original.amount
       OR (SELECT count(*) FROM credit_rehearsal.posted p WHERE (p.org,p.source)=(original.org,original.id))<>2 THEN
        RAISE EXCEPTION 'Restored original line disagrees with its archived snapshot';
    END IF;

    -- Rebuild the remaining amount in chronological quantity order from frozen
    -- postings, not PDF totals, editable drafts or the last posting's balance.
    FOR credit IN
        SELECT p.* FROM credit_rehearsal.posted p
        WHERE (p.org,p.source)=(original.org,original.id)
        ORDER BY (p.snapshot#>>'{lines,0,previouslyCreditedQuantity}')::numeric
    LOOP
        chosen:=credit.snapshot#>'{lines,0}';
        credit_index:=credit_index+1;
        IF credit.snapshot->>'sourceReference' IS DISTINCT FROM original.reference
           OR credit.snapshot->>'source' IS DISTINCT FROM original.id::text
           OR credit.snapshot->>'organization' IS DISTINCT FROM original.org::text
           OR jsonb_array_length(credit.snapshot->'lines') IS DISTINCT FROM 1
           OR (chosen->>'position')::int IS DISTINCT FROM 0
           OR (chosen->>'quantity')::numeric IS DISTINCT FROM 1.2500
           OR (chosen->>'previouslyCreditedQuantity')::numeric IS DISTINCT FROM credited_qty
           OR (credit.snapshot->>'priorCredits')::numeric IS DISTINCT FROM credited_value
           OR (chosen->>'amount')::numeric IS DISTINCT FROM credit.amount
           OR (credit.snapshot->>'creditTotal')::numeric IS DISTINCT FROM credit.amount THEN
            RAISE EXCEPTION 'Restored credit does not match the frozen original and preceding balance';
        END IF;
        credited_qty:=credited_qty+(chosen->>'quantity')::numeric;
        credited_value:=credited_value+credit.amount;
        IF credited_value IS DISTINCT FROM round(original.net*credited_qty/original.quantity,2)
           OR original.amount-credited_value IS DISTINCT FROM expected_remaining[credit_index]
           OR (credit.snapshot->>'netInvoice')::numeric IS DISTINCT FROM original.amount-credited_value
           OR (credit.snapshot->>'openReceivable')::numeric IS DISTINCT FROM original.amount-credited_value
           OR (credit.snapshot->>'cashAllocated')::numeric IS DISTINCT FROM 0::numeric
           OR (credit.snapshot->>'potentialOverpayment')::numeric IS DISTINCT FROM 0::numeric THEN
            RAISE EXCEPTION 'Restored credit balance does not reconcile to the cent';
        END IF;
    END LOOP;
    IF credit_index<>2 OR credited_qty IS DISTINCT FROM original.quantity
       OR credited_value IS DISTINCT FROM original.amount THEN
        RAISE EXCEPTION 'Restored credits do not exhaust the synthetic original';
    END IF;

    IF current_database() <> 'mybiz_credit_restored' THEN RETURN; END IF;
    BEGIN
        INSERT INTO credit_rehearsal.drafts(org,id,source,version,reason,selected)
            VALUES(original.org,probe,original.id,1,'Synthetic extra credit after restore','{"0":"0.0001"}');
        PERFORM credit_rehearsal.project_credit(original.org,original.id,probe,1);
        RAISE EXCEPTION 'Restored ledger allowed a projection beyond the original quantity';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM <> 'Credit exceeds original quantity' THEN RAISE; END IF;
    END;
    -- The exception also rolled back the probe draft. No write-path guard was relaxed.
    IF EXISTS (SELECT 1 FROM credit_rehearsal.drafts WHERE id=probe) THEN
        RAISE EXCEPTION 'Extra credit probe unexpectedly persisted a draft';
    END IF;
    SELECT c.org,c.request,c.source,p.actor,p.draft,p.version,p.review
        INTO STRICT sample
        FROM credit_rehearsal.sample_credit_pairs c JOIN credit_rehearsal.posted p USING(org,request,source)
        ORDER BY p.amount LIMIT 1;
    BEGIN
        UPDATE credit_rehearsal.sample_credit_pairs SET en=sl
            WHERE (org,request)=(sample.org,sample.request);
        RAISE EXCEPTION 'Restored credit PDFs unexpectedly mutable';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        DELETE FROM credit_rehearsal.sample_originals WHERE (org,source)=(sample.org,sample.source);
        RAISE EXCEPTION 'Restored original unexpectedly mutable';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        PERFORM credit_rehearsal.rehearse_post(sample.org,sample.source,sample.draft,
            sample.version,sample.actor,sample.request,sample.review);
        RAISE EXCEPTION 'Restored rehearsal unexpectedly accepted a posting call';
    EXCEPTION WHEN SQLSTATE '55000' THEN NULL;
    END;
END;
$check$;

COPY (
    SELECT c.org,c.request,c.source,p.amount,p.actor,p.draft,p.version,p.review,
        encode(convert_to(p.snapshot::text,'UTF8'),'hex') AS credit_snapshot,
        encode(c.credit_snapshot_hash,'hex') AS credit_snapshot_hash,
        encode(c.sl,'hex') AS credit_sl,encode(c.sl_hash,'hex') AS credit_sl_hash,
        encode(c.en,'hex') AS credit_en,encode(c.en_hash,'hex') AS credit_en_hash,
        encode(convert_to(o.invoice_snapshot,'UTF8'),'hex') AS original_snapshot,
        encode(c.original_hash,'hex') AS original_snapshot_hash,
        encode(o.sl,'hex') AS original_sl,encode(o.sl_hash,'hex') AS original_sl_hash,
        encode(o.en,'hex') AS original_en,encode(o.en_hash,'hex') AS original_en_hash
    FROM credit_rehearsal.sample_credit_pairs c
    JOIN credit_rehearsal.posted p USING (org,request,source)
    JOIN credit_rehearsal.sample_originals o USING (org,source)
    ORDER BY c.org,c.request
) TO STDOUT;
