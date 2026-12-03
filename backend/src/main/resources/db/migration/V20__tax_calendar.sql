CREATE TABLE tax_calendar_profiles (
    organization_id uuid PRIMARY KEY REFERENCES organizations(id),
    revision integer NOT NULL CHECK (revision>0),
    prs_start date NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    recorded_by uuid NOT NULL REFERENCES users(id)
);

CREATE TABLE tax_calendar_advance_profiles (
    organization_id uuid NOT NULL REFERENCES tax_calendar_profiles(organization_id),
    due_year integer NOT NULL CHECK (due_year BETWEEN 2026 AND 2028),
    advance_cadence text NOT NULL CHECK (advance_cadence IN ('UNKNOWN','NONE','MONTHLY','QUARTERLY')),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    recorded_by uuid NOT NULL REFERENCES users(id),
    PRIMARY KEY (organization_id,due_year)
);

CREATE TABLE tax_calendar_marks (
    organization_id uuid NOT NULL REFERENCES tax_calendar_profiles(organization_id),
    task_key text NOT NULL CHECK (char_length(task_key) BETWEEN 1 AND 48),
    local_status text NOT NULL CHECK (local_status IN ('OPEN','DONE','NOT_APPLICABLE')),
    updated_by uuid NOT NULL REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,task_key)
);
