ALTER TABLE invoice_vat_attestations
    ADD COLUMN furs_status varchar(16),
    ADD CONSTRAINT invoice_vat_attestations_furs_status_check
        CHECK (furs_status IS NULL OR (status = 'OTHER' AND furs_status IN ('IDENTIFIED', 'LIMITED', 'GROUP')));
