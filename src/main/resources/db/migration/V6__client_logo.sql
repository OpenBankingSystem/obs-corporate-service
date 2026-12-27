-- Logo metadata stays on the card row; the image is kept apart so card reads and pages never load it.
ALTER TABLE corporate.clients
    ADD COLUMN logo_media_type varchar(32) CHECK (logo_media_type IN ('image/png', 'image/jpeg', 'image/webp')),
    ADD COLUMN logo_size integer CHECK (logo_size BETWEEN 1 AND 524288),
    ADD COLUMN logo_sha256 char(64) CHECK (logo_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT clients_logo_complete CHECK (
        (logo_media_type IS NULL AND logo_size IS NULL AND logo_sha256 IS NULL)
        OR (logo_media_type IS NOT NULL AND logo_size IS NOT NULL AND logo_sha256 IS NOT NULL));

CREATE TABLE corporate.client_logos (
    client_id uuid PRIMARY KEY REFERENCES corporate.clients(client_id),
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 524288)
);
