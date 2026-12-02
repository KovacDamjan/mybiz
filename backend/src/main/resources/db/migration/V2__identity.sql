CREATE TABLE users (
 id uuid PRIMARY KEY,
 username varchar(100) NOT NULL UNIQUE,
 password_hash varchar(255) NOT NULL,
 enabled boolean NOT NULL DEFAULT true,
 locale varchar(2) NOT NULL DEFAULT 'sl' CHECK (locale IN ('sl','en')),
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE memberships (
 user_id uuid NOT NULL REFERENCES users(id),
 organization_id uuid NOT NULL REFERENCES organizations(id),
 role varchar(20) NOT NULL CHECK (role IN ('OWNER','MEMBER','VIEWER')),
 PRIMARY KEY (user_id,organization_id)
);
