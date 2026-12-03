-- Freeze the displayed seller and customer for a saved quote version. No bank details are copied.
CREATE FUNCTION build_quote_party_snapshot(p_org uuid,p_partner uuid) RETURNS jsonb
LANGUAGE sql STABLE AS $$
    SELECT jsonb_build_object(
        'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
            'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number),
        'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
            'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number)
    )
    FROM organizations o JOIN business_partners p ON p.organization_id=o.id
    WHERE o.id=p_org AND p.id=p_partner;
$$;
ALTER TABLE sales_quotes ADD COLUMN party_snapshot jsonb;
-- Older quotes did not store their parties; their first snapshot uses the profiles at upgrade.
UPDATE sales_quotes q SET party_snapshot=build_quote_party_snapshot(q.organization_id,q.partner_id);
ALTER TABLE sales_quotes ALTER COLUMN party_snapshot SET NOT NULL;
ALTER TABLE sales_quotes ADD CONSTRAINT sales_quote_snapshot_parties CHECK (
    jsonb_typeof(party_snapshot)='object' AND party_snapshot ? 'seller' AND party_snapshot ? 'buyer'
);
