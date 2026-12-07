ALTER TABLE invoice_vat_attestations
    ADD COLUMN furs_status varchar(16),
    ADD COLUMN furs_tax_number varchar(8),
    ADD CONSTRAINT invoice_vat_attestations_furs_status_check
        CHECK (
            (furs_status IS NULL AND furs_tax_number IS NULL)
            OR (status = 'OTHER' AND furs_status IS NOT NULL AND furs_status IN ('IDENTIFIED', 'LIMITED', 'GROUP')
                AND furs_tax_number IS NOT NULL AND furs_tax_number ~ '^[1-9][0-9]{7}$')
        );
