CREATE TABLE organizations (
 id uuid PRIMARY KEY,
 legal_name varchar(255) NOT NULL CHECK (length(trim(legal_name)) > 0),
 created_at timestamptz NOT NULL DEFAULT now()
);
