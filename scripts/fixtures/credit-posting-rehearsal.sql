-- Test fixture only. Never load this file through Flyway or an application datasource.
\set ON_ERROR_STOP on
DO $guard$
BEGIN
    IF current_database() <> 'mybiz_credit_rehearsal'
        OR to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        RAISE EXCEPTION 'A dedicated disposable credit rehearsal database is required';
    END IF;
END;
$guard$;
CREATE SCHEMA credit_rehearsal;
SET search_path=credit_rehearsal,pg_catalog;

CREATE TABLE organizations (id uuid PRIMARY KEY);
CREATE TABLE owners (
    org uuid NOT NULL REFERENCES organizations(id), actor uuid NOT NULL, PRIMARY KEY(org,actor)
);
CREATE TABLE invoices (
    org uuid NOT NULL, id uuid NOT NULL, reference text NOT NULL,
    amount numeric(24,2) NOT NULL CHECK(amount>0),
    PRIMARY KEY(org,id)
);
-- Immutable postings of synthetic, already received funds; never moves money.
CREATE TABLE receipt_allocations (
    org uuid NOT NULL, request uuid NOT NULL, source uuid NOT NULL, actor uuid NOT NULL,
    amount numeric(24,2) NOT NULL CHECK(amount>0),
    PRIMARY KEY(org,request), FOREIGN KEY(org,source) REFERENCES invoices(org,id)
);
CREATE INDEX receipt_source ON receipt_allocations(org,source);

CREATE TABLE invoice_lines (
    org uuid NOT NULL, source uuid NOT NULL, position integer NOT NULL CHECK(position>=0),
    quantity numeric(16,4) NOT NULL CHECK(quantity>0), net numeric(24,2) NOT NULL CHECK(net>=0),
    PRIMARY KEY(org,source,position),
    FOREIGN KEY(org,source) REFERENCES invoices(org,id)
);
CREATE TABLE drafts (
    org uuid NOT NULL, id uuid NOT NULL, source uuid NOT NULL,
    version bigint NOT NULL CHECK(version>0), reason text NOT NULL CHECK(btrim(reason)<>''),
    selected jsonb NOT NULL CHECK(jsonb_typeof(selected)='object' AND selected<>'{}'::jsonb),
    PRIMARY KEY(org,id), UNIQUE(org,id,source),
    FOREIGN KEY(org,source) REFERENCES invoices(org,id)
);
CREATE TABLE posted (
    org uuid NOT NULL, request uuid NOT NULL, draft uuid NOT NULL, source uuid NOT NULL,
    version bigint NOT NULL, actor uuid NOT NULL, review text NOT NULL, snapshot jsonb NOT NULL,
    amount numeric(24,2) NOT NULL CHECK(amount>0),
    PRIMARY KEY(org,request), UNIQUE(org,request,source), UNIQUE(org,draft),
    FOREIGN KEY(org,draft,source) REFERENCES drafts(org,id,source),
    FOREIGN KEY(org,source) REFERENCES invoices(org,id)
);
CREATE INDEX posted_history ON posted(org,source);
CREATE FUNCTION locked_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Rehearsed ledger records are append-only' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER posted_immutable BEFORE UPDATE OR DELETE ON posted FOR EACH ROW EXECUTE FUNCTION locked_snapshot();
CREATE TRIGGER posted_not_truncatable BEFORE TRUNCATE ON posted FOR EACH STATEMENT EXECUTE FUNCTION locked_snapshot();

-- Only for the offline acceptance proof. Paired rows cannot hold a single
-- language and are linked to both the posted correction and the frozen original.
CREATE TABLE sample_originals (
    org uuid NOT NULL, source uuid NOT NULL,
    invoice_snapshot text NOT NULL,
    snapshot_hash bytea NOT NULL CHECK(snapshot_hash=sha256(convert_to(invoice_snapshot,'UTF8'))),
    sl bytea NOT NULL CHECK(octet_length(sl) BETWEEN 6 AND 8388608 AND substring(sl,1,5)=decode('255044462d','hex')),
    en bytea NOT NULL CHECK(octet_length(en) BETWEEN 6 AND 8388608 AND substring(en,1,5)=decode('255044462d','hex')),
    sl_hash bytea GENERATED ALWAYS AS (sha256(sl)) STORED,
    en_hash bytea GENERATED ALWAYS AS (sha256(en)) STORED,
    PRIMARY KEY(org,source), UNIQUE(org,source,snapshot_hash),
    FOREIGN KEY(org,source) REFERENCES invoices(org,id)
);
CREATE TABLE sample_credit_pairs (
    org uuid NOT NULL, request uuid NOT NULL, source uuid NOT NULL,
    original_hash bytea NOT NULL, credit_snapshot_hash bytea NOT NULL CHECK(octet_length(credit_snapshot_hash)=32),
    sl bytea NOT NULL CHECK(octet_length(sl) BETWEEN 6 AND 8388608 AND substring(sl,1,5)=decode('255044462d','hex')),
    en bytea NOT NULL CHECK(octet_length(en) BETWEEN 6 AND 8388608 AND substring(en,1,5)=decode('255044462d','hex')),
    sl_hash bytea GENERATED ALWAYS AS (sha256(sl)) STORED,
    en_hash bytea GENERATED ALWAYS AS (sha256(en)) STORED,
    PRIMARY KEY(org,request),
    FOREIGN KEY(org,request,source) REFERENCES posted(org,request,source),
    FOREIGN KEY(org,source,original_hash) REFERENCES sample_originals(org,source,snapshot_hash)
);
CREATE FUNCTION verify_sample_credit_snapshot() RETURNS trigger LANGUAGE plpgsql
SET search_path=credit_rehearsal,pg_catalog AS $$
BEGIN
    IF NEW.credit_snapshot_hash IS DISTINCT FROM (
        SELECT sha256(convert_to(snapshot::text,'UTF8')) FROM posted
        WHERE (org,request,source)=(NEW.org,NEW.request,NEW.source)
    ) THEN
        RAISE EXCEPTION 'Sample credit differs from the frozen posting' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER sample_credit_snapshot BEFORE INSERT ON sample_credit_pairs
    FOR EACH ROW EXECUTE FUNCTION verify_sample_credit_snapshot();
CREATE TRIGGER samples_immutable BEFORE UPDATE OR DELETE ON sample_credit_pairs
    FOR EACH ROW EXECUTE FUNCTION locked_snapshot();
CREATE TRIGGER samples_not_truncatable BEFORE TRUNCATE ON sample_credit_pairs
    FOR EACH STATEMENT EXECUTE FUNCTION locked_snapshot();
CREATE TRIGGER originals_immutable BEFORE UPDATE OR DELETE ON sample_originals
    FOR EACH ROW EXECUTE FUNCTION locked_snapshot();
CREATE TRIGGER originals_not_truncatable BEFORE TRUNCATE ON sample_originals
    FOR EACH STATEMENT EXECUTE FUNCTION locked_snapshot();

CREATE TRIGGER allocations_immutable BEFORE UPDATE OR DELETE ON receipt_allocations
    FOR EACH ROW EXECUTE FUNCTION locked_snapshot();
CREATE TRIGGER allocations_not_truncatable BEFORE TRUNCATE ON receipt_allocations
    FOR EACH STATEMENT EXECUTE FUNCTION locked_snapshot();

CREATE FUNCTION lock_rehearsal_organization(p_org uuid,p_actor uuid) RETURNS void
LANGUAGE plpgsql VOLATILE SET search_path=credit_rehearsal,pg_catalog AS $$
BEGIN
    IF current_database()<>'mybiz_credit_rehearsal'
        OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'Disposable rehearsal and read committed transactions only' USING ERRCODE='55000';
    END IF;
    PERFORM 1 FROM owners m WHERE (m.org,m.actor)=(p_org,p_actor) FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Owner required' USING ERRCODE='42501'; END IF;
    -- Match application's receipt writer: tenant lock before reading allocations.
    PERFORM 1 FROM organizations o WHERE o.id=p_org FOR NO KEY UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Organization unavailable' USING ERRCODE='P0002'; END IF;
END;
$$;

CREATE FUNCTION allocated_cash(p_org uuid,p_source uuid) RETURNS numeric
LANGUAGE sql STABLE SET search_path=credit_rehearsal,pg_catalog AS $$
    SELECT coalesce(sum(amount),0.00) FROM receipt_allocations a WHERE (a.org,a.source)=(p_org,p_source);
$$;

CREATE FUNCTION rehearse_allocate(p_org uuid,p_source uuid,p_actor uuid,p_request uuid,p_amount numeric)
RETURNS numeric LANGUAGE plpgsql VOLATILE SET search_path=credit_rehearsal,pg_catalog AS $$
DECLARE
    inv invoices%ROWTYPE;
    old receipt_allocations%ROWTYPE;
    room numeric;
BEGIN
    IF p_request IS NULL OR p_amount IS NULL OR p_amount<=0 OR p_amount>=1e22
        OR scale(p_amount)>2 OR p_amount::text IN ('NaN','Infinity','-Infinity') THEN
        RAISE EXCEPTION 'Positive cent allocation and request key required' USING ERRCODE='22023';
    END IF;
    PERFORM lock_rehearsal_organization(p_org,p_actor);
    SELECT i.* INTO inv FROM invoices i WHERE (i.org,i.id)=(p_org,p_source) FOR NO KEY UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Source unavailable' USING ERRCODE='P0002'; END IF;
    SELECT a.* INTO old FROM receipt_allocations a WHERE (a.org,a.request)=(p_org,p_request);
    IF FOUND THEN
        IF (old.source,old.actor,old.amount) IS DISTINCT FROM (p_source,p_actor,p_amount) THEN
            RAISE EXCEPTION 'Request key belongs to a different receipt allocation' USING ERRCODE='23505';
        END IF;
        RETURN old.amount;
    END IF;
    SELECT inv.amount-coalesce(sum(p.amount),0)-allocated_cash(p_org,p_source) INTO room
        FROM posted p WHERE (p.org,p.source)=(p_org,p_source);
    IF p_amount>greatest(room,0) THEN
        RAISE EXCEPTION 'Amount exceeds net receivable' USING ERRCODE='23514';
    END IF;
    INSERT INTO receipt_allocations(org,request,source,actor,amount)
        VALUES(p_org,p_request,p_source,p_actor,p_amount);
    RETURN p_amount;
END;
$$;

CREATE FUNCTION fingerprint(value jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT
SET search_path=credit_rehearsal,pg_catalog AS $$
    SELECT encode(sha256(convert_to(value::text,'UTF8')),'hex');
$$;

CREATE FUNCTION project_credit(p_org uuid,p_source uuid,p_draft uuid,p_version bigint) RETURNS jsonb
LANGUAGE plpgsql STABLE SET search_path=credit_rehearsal,pg_catalog AS $$
DECLARE
    inv invoices%ROWTYPE;
    selection drafts%ROWTYPE;
    item record;
    original invoice_lines%ROWTYPE;
    qty numeric;
    prior_qty numeric;
    prior_value numeric;
    prior_total numeric;
    marginal numeric;
    credit_total numeric := 0;
    net_remaining numeric;
    cash numeric;
    changes jsonb := '[]'::jsonb;
BEGIN
    SELECT i.* INTO inv FROM invoices i WHERE (i.org,i.id)=(p_org,p_source);
    IF NOT FOUND THEN RAISE EXCEPTION 'Source unavailable' USING ERRCODE='P0002'; END IF;
    SELECT d.* INTO selection FROM drafts d WHERE (d.org,d.id,d.source)=(p_org,p_draft,p_source);
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft unavailable' USING ERRCODE='P0002'; END IF;
    IF selection.version IS DISTINCT FROM p_version THEN
        RAISE EXCEPTION 'Draft version changed' USING ERRCODE='40001';
    END IF;
    IF inv.amount IS DISTINCT FROM (SELECT sum(l.net) FROM invoice_lines l WHERE (l.org,l.source)=(p_org,p_source)) THEN
        RAISE EXCEPTION 'Original line totals do not reconcile' USING ERRCODE='23514';
    END IF;
    SELECT coalesce(sum(p.amount),0::numeric) INTO prior_total FROM posted p WHERE (p.org,p.source)=(p_org,p_source);
    FOR item IN SELECT k,v FROM jsonb_each_text(selection.selected) AS e(k,v) ORDER BY k LOOP
        IF item.k !~ '^(0|[1-9][0-9]{0,8})$' OR item.v IS NULL OR item.v !~ '^[0-9]{1,12}([.][0-9]{1,4})?$' THEN
            RAISE EXCEPTION 'Invalid quantity or original line' USING ERRCODE='23514';
        END IF;
        qty := item.v::numeric;
        SELECT l.* INTO original FROM invoice_lines l
            WHERE (l.org,l.source,l.position)=(p_org,p_source,item.k::integer);
        IF NOT FOUND OR qty<=0 THEN RAISE EXCEPTION 'Invalid original line selection' USING ERRCODE='23514'; END IF;
        SELECT coalesce(sum(l.quantity),0),coalesce(sum(l.amount),0) INTO prior_qty,prior_value FROM posted p
        CROSS JOIN LATERAL jsonb_to_recordset(p.snapshot->'lines') AS l(position integer,quantity numeric,amount numeric)
        WHERE (p.org,p.source)=(p_org,p_source) AND l.position=original.position;
        IF prior_value<>round(original.net*prior_qty/original.quantity,2) THEN
            RAISE EXCEPTION 'Posted line does not reconcile' USING ERRCODE='23514';
        END IF;
        IF prior_qty+qty>original.quantity THEN
            RAISE EXCEPTION 'Credit exceeds original quantity' USING ERRCODE='23514';
        END IF;
        marginal:=round(original.net*(prior_qty+qty)/original.quantity,2)-round(original.net*prior_qty/original.quantity,2);
        credit_total:=credit_total+marginal;
        changes:=changes || jsonb_build_array(jsonb_build_object('position',original.position,'quantity',qty,
            'previouslyCreditedQuantity',prior_qty,'amount',marginal));
    END LOOP;
    IF credit_total<=0 OR prior_total+credit_total>inv.amount THEN
        RAISE EXCEPTION 'Credit amount must be positive and within remaining original value' USING ERRCODE='23514';
    END IF;
    net_remaining:=inv.amount-prior_total-credit_total;
    cash:=allocated_cash(p_org,p_source);
    RETURN jsonb_build_object('mode','REHEARSAL','organization',p_org,'source',p_source,'sourceReference',inv.reference,
        'draft',p_draft,'version',p_version,'reason',selection.reason,'lines',changes,
        'priorCredits',round(prior_total,2),'creditTotal',round(credit_total,2),'netInvoice',round(net_remaining,2),
        'cashAllocated',cash,'openReceivable',greatest(net_remaining-cash,0.00),
        'potentialOverpayment',greatest(cash-net_remaining,0.00));
END;
$$;

CREATE FUNCTION rehearse_post(p_org uuid,p_source uuid,p_draft uuid,p_version bigint,p_actor uuid,p_request uuid,p_review text)
RETURNS jsonb LANGUAGE plpgsql VOLATILE SET search_path=credit_rehearsal,pg_catalog AS $$
DECLARE
    old posted%ROWTYPE;
    projected jsonb;
BEGIN
    IF p_request IS NULL OR p_review IS NULL OR p_review !~ '^[0-9a-f]{64}$' THEN
        RAISE EXCEPTION 'Explicit review required' USING ERRCODE='22023';
    END IF;
    PERFORM lock_rehearsal_organization(p_org,p_actor);
    -- All postings on one original are serialized, regardless of which draft they use.
    PERFORM 1 FROM invoices i WHERE (i.org,i.id)=(p_org,p_source) FOR NO KEY UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Source unavailable' USING ERRCODE='P0002'; END IF;
    SELECT p.* INTO old FROM posted p WHERE (p.org,p.request)=(p_org,p_request);
    IF FOUND THEN
        IF (old.source,old.draft,old.version,old.actor,old.review)
            IS DISTINCT FROM (p_source,p_draft,p_version,p_actor,p_review) THEN
            RAISE EXCEPTION 'Request key belongs to a different posting' USING ERRCODE='23505';
        END IF;
        RETURN old.snapshot;
    END IF;
    PERFORM 1 FROM drafts d WHERE (d.org,d.id,d.source)=(p_org,p_draft,p_source) AND d.version=p_version FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Draft changed or unavailable' USING ERRCODE='40001'; END IF;
    IF EXISTS (SELECT 1 FROM posted p WHERE (p.org,p.draft)=(p_org,p_draft)) THEN
        RAISE EXCEPTION 'Draft already posted' USING ERRCODE='23505';
    END IF;
    -- The projection is computed with a fresh snapshot after acquiring the locks.
    projected:=project_credit(p_org,p_source,p_draft,p_version);
    IF fingerprint(projected) IS DISTINCT FROM p_review THEN
        RAISE EXCEPTION 'Posting review changed' USING ERRCODE='40001';
    END IF;
    INSERT INTO posted(org,request,draft,source,version,actor,review,snapshot,amount)
    VALUES(p_org,p_request,p_draft,p_source,p_version,p_actor,p_review,projected,(projected->>'creditTotal')::numeric);
    RETURN projected;
END;
$$;
