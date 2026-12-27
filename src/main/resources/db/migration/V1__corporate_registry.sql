CREATE TABLE corporate.customers (
    id uuid PRIMARY KEY,
    kind varchar(32) NOT NULL CHECK (kind IN ('SOLE_PROPRIETOR', 'LIMITED_LIABILITY', 'JOINT_STOCK', 'OTHER_LEGAL_ENTITY')),
    legal_name varchar(255) NOT NULL,
    short_name varchar(255),
    country_code char(2) NOT NULL,
    identifier_scheme varchar(32) NOT NULL CHECK (identifier_scheme IN ('EDRPOU', 'TAX_NUMBER', 'PASSPORT', 'FOREIGN_REGISTRATION')),
    identifier_value varchar(100) NOT NULL,
    provider_code varchar(64) NOT NULL,
    bank_customer_id varchar(100) NOT NULL,
    resident boolean NOT NULL,
    bank_type_code varchar(32),
    email varchar(255),
    phone varchar(32),
    registration_number varchar(255),
    registration_date date,
    registration_place varchar(255),
    tax_id varchar(20),
    tax_registration_number varchar(100),
    tax_registration_date date,
    state varchar(16) NOT NULL CHECK (state IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    closed_at timestamptz,
    UNIQUE (country_code, identifier_scheme, identifier_value),
    UNIQUE (provider_code, bank_customer_id),
    CHECK ((state = 'CLOSED' AND closed_at IS NOT NULL) OR (state <> 'CLOSED' AND closed_at IS NULL))
);
CREATE INDEX customers_page_idx ON corporate.customers(created_at, id);
CREATE INDEX customers_kind_page_idx ON corporate.customers(kind, created_at, id);
CREATE INDEX customers_state_page_idx ON corporate.customers(state, created_at, id);

CREATE TABLE corporate.customer_addresses (
    customer_id uuid NOT NULL REFERENCES corporate.customers(id),
    address_type varchar(8) NOT NULL CHECK (address_type IN ('LEGAL', 'POSTAL')),
    country_code char(2) NOT NULL,
    region varchar(100), city varchar(100), full_address varchar(1000),
    postal_code varchar(20), street varchar(255), building varchar(50),
    PRIMARY KEY (customer_id, address_type)
);
CREATE TABLE corporate.customer_activities (
    customer_id uuid NOT NULL REFERENCES corporate.customers(id),
    code varchar(25) NOT NULL,
    name varchar(255) NOT NULL,
    is_primary boolean NOT NULL,
    PRIMARY KEY (customer_id, code)
);
CREATE UNIQUE INDEX customer_one_primary_activity_idx ON corporate.customer_activities(customer_id) WHERE is_primary;

CREATE TABLE corporate.mutation_receipts (
    caller varchar(512) NOT NULL,
    operation varchar(64) NOT NULL,
    request_key varchar(128) NOT NULL,
    fingerprint bytea NOT NULL CHECK (octet_length(fingerprint) = 32),
    response bytea NOT NULL,
    recorded_at timestamptz NOT NULL,
    PRIMARY KEY (caller, operation, request_key)
);
CREATE TABLE corporate.registry_audit (
    event_id uuid PRIMARY KEY,
    customer_id uuid NOT NULL REFERENCES corporate.customers(id),
    caller varchar(512) NOT NULL,
    action varchar(64) NOT NULL,
    revision bigint NOT NULL,
    occurred_at timestamptz NOT NULL
);
CREATE INDEX registry_audit_customer_idx ON corporate.registry_audit(customer_id, occurred_at);
