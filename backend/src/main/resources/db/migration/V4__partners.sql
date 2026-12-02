CREATE TABLE business_partners (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id),
 name varchar(255) NOT NULL CHECK(length(trim(name))>0), address varchar(255) NOT NULL DEFAULT '',
 postal_code varchar(20) NOT NULL DEFAULT '', city varchar(100) NOT NULL DEFAULT '',
 country varchar(2) NOT NULL CHECK(country ~ '^[A-Z]{2}$'), tax_number varchar(30) NOT NULL DEFAULT '',
 registration_number varchar(30) NOT NULL DEFAULT '', email varchar(254) NOT NULL DEFAULT '',
 contact varchar(150) NOT NULL DEFAULT '', notes text NOT NULL DEFAULT '',
 kind varchar(10) NOT NULL CHECK(kind IN ('CUSTOMER','SUPPLIER','BOTH')),
 payment_days integer NOT NULL CHECK(payment_days BETWEEN 0 AND 365),
 discount numeric(5,2) NOT NULL CHECK(discount BETWEEN 0 AND 100),
 active boolean NOT NULL DEFAULT true, UNIQUE(organization_id,id)
);
CREATE INDEX partners_org_name ON business_partners(organization_id,name);
