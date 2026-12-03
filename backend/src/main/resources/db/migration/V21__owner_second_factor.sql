ALTER TABLE users ADD COLUMN auth_revision bigint NOT NULL DEFAULT 0 CHECK (auth_revision>=0);

CREATE TABLE user_second_factors (
    user_id uuid PRIMARY KEY REFERENCES users(id),
    encrypted_secret text NOT NULL,
    last_step bigint NOT NULL CHECK (last_step>=0),
    failures integer NOT NULL DEFAULT 0 CHECK (failures BETWEEN 0 AND 5),
    locked_until timestamptz,
    enabled_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE user_mfa_enrollments (
    user_id uuid PRIMARY KEY REFERENCES users(id),
    enrollment_id uuid NOT NULL,
    encrypted_secret text NOT NULL,
    expires_at timestamptz NOT NULL,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5)
);

CREATE TABLE user_mfa_recovery_codes (
    user_id uuid NOT NULL REFERENCES user_second_factors(user_id) ON DELETE CASCADE,
    digest text NOT NULL CHECK (digest ~ '^[0-9a-f]{64}$'),
    used_at timestamptz,
    PRIMARY KEY (user_id,digest)
);

CREATE TABLE user_mfa_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    action text NOT NULL CHECK (action IN ('ENABLED','DISABLED')),
    recorded_at timestamptz NOT NULL DEFAULT now()
);

CREATE FUNCTION protect_user_mfa_audit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Authentication changes are append-only' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER user_mfa_audit_history BEFORE UPDATE OR DELETE ON user_mfa_audit
FOR EACH ROW EXECUTE FUNCTION protect_user_mfa_audit();
