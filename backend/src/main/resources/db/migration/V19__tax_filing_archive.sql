-- An owner-entered local archive of already filed documents, not a filing integration.
CREATE TABLE tax_filing_archive (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    tax_year integer NOT NULL CHECK (tax_year BETWEEN 1900 AND 9998),
    id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('ORIGINAL','CORRECTION')),
    edp_reference text NOT NULL CHECK (edp_reference ~ '^EDP-[A-Z0-9]+(-[A-Z0-9]+)*$' AND char_length(edp_reference)<=65),
    filed_on date NOT NULL CHECK (extract(year from filed_on)>=tax_year),
    review_revision integer,
    prior_id uuid,
    note text NOT NULL CHECK (char_length(note)<=400),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,tax_year,id),
    FOREIGN KEY (organization_id,tax_year,review_revision) REFERENCES annual_tax_review_revisions(organization_id,tax_year,revision),
    FOREIGN KEY (organization_id,tax_year,prior_id) REFERENCES tax_filing_archive(organization_id,tax_year,id),
    CHECK (prior_id IS NULL OR (kind='CORRECTION' AND prior_id<>id))
);
CREATE INDEX tax_filing_archive_date ON tax_filing_archive(organization_id,tax_year,filed_on DESC,id);
CREATE INDEX tax_filing_archive_reference ON tax_filing_archive(organization_id,tax_year,edp_reference);

CREATE TABLE tax_filing_archive_files (
    organization_id uuid NOT NULL,
    tax_year integer NOT NULL,
    filing_id uuid NOT NULL,
    slot text NOT NULL CHECK (slot IN ('RETURN_COPY','RECEIPT')),
    file_name text NOT NULL CHECK (char_length(file_name) BETWEEN 1 AND 120),
    format text NOT NULL CHECK (format IN ('PDF','XML')),
    sha256 text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,tax_year,filing_id,slot),
    FOREIGN KEY (organization_id,tax_year,filing_id) REFERENCES tax_filing_archive(organization_id,tax_year,id),
    CHECK (slot<>'RECEIPT' OR format='XML')
);

CREATE TABLE tax_filing_archive_invalidations (
    organization_id uuid NOT NULL,
    tax_year integer NOT NULL,
    filing_id uuid NOT NULL,
    reason text NOT NULL CHECK (char_length(btrim(reason)) BETWEEN 1 AND 400),
    recorded_by uuid NOT NULL REFERENCES users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,tax_year,filing_id),
    FOREIGN KEY (organization_id,tax_year,filing_id) REFERENCES tax_filing_archive(organization_id,tax_year,id)
);

CREATE TRIGGER tax_filing_archive_history BEFORE UPDATE OR DELETE ON tax_filing_archive
FOR EACH ROW EXECUTE FUNCTION protect_annual_tax_review();
CREATE TRIGGER tax_filing_files_history BEFORE UPDATE OR DELETE ON tax_filing_archive_files
FOR EACH ROW EXECUTE FUNCTION protect_annual_tax_review();
CREATE TRIGGER tax_filing_invalidation_history BEFORE UPDATE OR DELETE ON tax_filing_archive_invalidations
FOR EACH ROW EXECUTE FUNCTION protect_annual_tax_review();
