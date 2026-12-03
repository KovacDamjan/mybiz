-- Record actual insertion order after waiting on the organization's writer lock.
ALTER TABLE price_history ALTER COLUMN changed_at SET DEFAULT clock_timestamp();
CREATE INDEX price_history_by_product ON price_history(organization_id,product_id,changed_at DESC,id DESC);
