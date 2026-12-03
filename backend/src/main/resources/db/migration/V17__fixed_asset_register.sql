CREATE TABLE fixed_assets (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    id uuid NOT NULL,
    register_number bigint NOT NULL CHECK (register_number > 0),
    description text NOT NULL CHECK (char_length(btrim(description)) BETWEEN 1 AND 200),
    PRIMARY KEY (organization_id,id),
    UNIQUE (organization_id,register_number)
);

CREATE TABLE fixed_asset_movements (
    organization_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    sequence integer NOT NULL CHECK (sequence > 0),
    movement_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('ACQUISITION','INCREASE','DISPOSAL','VOID')),
    occurred_on date NOT NULL,
    document_reference text NOT NULL CHECK (char_length(document_reference) <= 160),
    amount numeric(24,2) CHECK (amount > 0),
    expense_id uuid,
    note text NOT NULL CHECK (char_length(note) <= 500),
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,asset_id,sequence),
    UNIQUE (organization_id,asset_id,movement_id),
    FOREIGN KEY (organization_id,asset_id) REFERENCES fixed_assets(organization_id,id),
    FOREIGN KEY (organization_id,expense_id) REFERENCES incoming_expenses(organization_id,id),
    CHECK ((sequence=1) = (kind='ACQUISITION')),
    CHECK ((kind IN ('ACQUISITION','INCREASE')) = (amount IS NOT NULL)),
    CHECK (expense_id IS NULL OR kind IN ('ACQUISITION','INCREASE')),
    CHECK ((kind='VOID' AND char_length(btrim(note))>0 AND document_reference='')
        OR (kind<>'VOID' AND char_length(btrim(document_reference))>0))
);
CREATE UNIQUE INDEX fixed_asset_single_disposal ON fixed_asset_movements(organization_id,asset_id) WHERE kind='DISPOSAL';
CREATE UNIQUE INDEX fixed_asset_single_void ON fixed_asset_movements(organization_id,asset_id) WHERE kind='VOID';

CREATE FUNCTION protect_fixed_asset_register() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Fixed asset register history is append-only' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER fixed_assets_history BEFORE UPDATE OR DELETE ON fixed_assets
FOR EACH ROW EXECUTE FUNCTION protect_fixed_asset_register();
CREATE TRIGGER fixed_asset_movements_history BEFORE UPDATE OR DELETE ON fixed_asset_movements
FOR EACH ROW EXECUTE FUNCTION protect_fixed_asset_register();

CREATE VIEW fixed_asset_summary AS
SELECT a.organization_id,a.id,a.register_number,a.description,
    acquired.occurred_on AS acquired_on, latest.sequence AS version, latest.occurred_on AS latest_on,
    CASE latest.kind WHEN 'VOID' THEN 'VOIDED' WHEN 'DISPOSAL' THEN 'DISPOSED' ELSE 'ACTIVE' END AS status,
    amounts.total_cost
FROM fixed_assets a
JOIN fixed_asset_movements acquired ON acquired.organization_id=a.organization_id AND acquired.asset_id=a.id AND acquired.sequence=1
CROSS JOIN LATERAL (
    SELECT kind,sequence,occurred_on FROM fixed_asset_movements
    WHERE organization_id=a.organization_id AND asset_id=a.id ORDER BY sequence DESC LIMIT 1
) latest
CROSS JOIN LATERAL (
    SELECT sum(amount) AS total_cost FROM fixed_asset_movements
    WHERE organization_id=a.organization_id AND asset_id=a.id
) amounts;
