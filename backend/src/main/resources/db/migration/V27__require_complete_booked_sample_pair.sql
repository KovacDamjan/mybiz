-- SAMPLE-only integrity; this migration does not expose a writer or create a legal archive.
CREATE FUNCTION assert_complete_booked_sample_pair(p_org uuid,p_draft uuid)
RETURNS void LANGUAGE plpgsql SET search_path=public,pg_catalog AS $$
DECLARE
    files bigint;
    valid boolean;
BEGIN
    SELECT count(*), coalesce(bool_and(
        a.file_name='SAMPLE-'||i.issue_year||'-'||i.sequence_number||'-'||a.language||'.pdf'
        AND a.snapshot_hash=encode(sha256(convert_to(i.snapshot::text,'UTF8')),'hex')
    ),false) INTO files,valid
    FROM booked_invoice_sample_pdfs a
    JOIN official_invoices i USING (organization_id,draft_id)
    WHERE a.organization_id=p_org AND a.draft_id=p_draft;
    -- The primary key and language constraint guarantee one of each when count is two.
    IF files<>2 OR NOT valid THEN
        RAISE EXCEPTION 'Booked SAMPLE archive must contain both correctly linked languages'
            USING ERRCODE='23514';
    END IF;
END;
$$;

-- Fail an upgrade of a damaged archive; never rewrite or silently discard saved bytes.
DO $preflight$
DECLARE
    pair record;
BEGIN
    FOR pair IN SELECT DISTINCT organization_id,draft_id FROM booked_invoice_sample_pdfs LOOP
        PERFORM assert_complete_booked_sample_pair(pair.organization_id,pair.draft_id);
    END LOOP;
END;
$preflight$;

CREATE FUNCTION enforce_complete_booked_sample_pair()
RETURNS trigger LANGUAGE plpgsql SET search_path=public,pg_catalog AS $$
BEGIN
    PERFORM assert_complete_booked_sample_pair(NEW.organization_id,NEW.draft_id);
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER booked_invoice_sample_pair_complete
    AFTER INSERT ON booked_invoice_sample_pdfs DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION enforce_complete_booked_sample_pair();
