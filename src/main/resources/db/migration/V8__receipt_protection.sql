-- Mark pre-existing snapshots as v1. New or updated rows must be authenticated v2.
ALTER TABLE corporate.mutation_receipts
    ADD COLUMN response_version smallint NOT NULL DEFAULT 1,
    ADD COLUMN response_algorithm varchar(32),
    ADD COLUMN response_key_id varchar(24);

ALTER TABLE corporate.mutation_receipts
    ALTER COLUMN response_version DROP DEFAULT,
    ADD CONSTRAINT receipt_encrypted CHECK (
        response_version = 2
        AND response_key_id IS NOT NULL AND response_key_id ~ '^[a-z0-9][a-z0-9-]{0,23}$'
        AND response_algorithm IS NOT NULL AND response_algorithm IN ('A256GCM', 'A256GCMSIV')
        AND octet_length(response) >= 28
    ) NOT VALID;

-- Operators can inventory retained key versions before retiring a key.
CREATE INDEX receipt_key_inventory ON corporate.mutation_receipts
    (response_version, response_key_id, response_algorithm);

-- A check is an AEAD tag over the key descriptor and an empty plaintext.
-- Keeping it after retirement prevents reuse of an old key ID on another rollout.
CREATE TABLE corporate.receipt_key_bindings (
    key_id varchar(24) PRIMARY KEY,
    algorithm varchar(32) NOT NULL,
    key_check bytea NOT NULL CHECK (octet_length(key_check) = 28),
    registered_at timestamptz NOT NULL DEFAULT now()
);
