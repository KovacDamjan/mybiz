ALTER TABLE organizations ADD COLUMN address varchar(255) NOT NULL DEFAULT '', ADD COLUMN postal_code varchar(20) NOT NULL DEFAULT '', ADD COLUMN city varchar(100) NOT NULL DEFAULT '', ADD COLUMN tax_number varchar(30) NOT NULL DEFAULT '', ADD COLUMN registration_number varchar(30) NOT NULL DEFAULT '', ADD COLUMN iban varchar(34) NOT NULL DEFAULT '';
CREATE TABLE service_categories (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), name varchar(120) NOT NULL, active boolean NOT NULL DEFAULT true,
 UNIQUE(organization_id,id), UNIQUE(organization_id,name)
);
CREATE TABLE units (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), name varchar(80) NOT NULL, symbol varchar(20) NOT NULL, active boolean NOT NULL DEFAULT true,
 UNIQUE(organization_id,id), UNIQUE(organization_id,symbol)
);
CREATE TABLE products (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), code varchar(40) NOT NULL, name varchar(200) NOT NULL, description text NOT NULL DEFAULT '',
 category_id uuid, unit_id uuid NOT NULL, price numeric(16,4) NOT NULL CHECK(price>=0), discount numeric(5,2) NOT NULL DEFAULT 0 CHECK(discount BETWEEN 0 AND 100), active boolean NOT NULL DEFAULT true,
 UNIQUE(organization_id,code), UNIQUE(organization_id,id),
 FOREIGN KEY(organization_id,category_id) REFERENCES service_categories(organization_id,id),
 FOREIGN KEY(organization_id,unit_id) REFERENCES units(organization_id,id)
);
CREATE TABLE price_history (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, product_id uuid NOT NULL, price numeric(16,4) NOT NULL, changed_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(organization_id,product_id) REFERENCES products(organization_id,id)
);
