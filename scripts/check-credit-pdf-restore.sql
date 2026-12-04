-- Byte-for-byte output for comparison inside a private CI scratch directory.
-- Do not run against production or print the companion byte report.
DO $check$
DECLARE sample record;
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
    IF current_database() <> 'mybiz_credit_restored' THEN RETURN; END IF;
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
