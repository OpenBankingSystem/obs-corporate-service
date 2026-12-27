-- Keep existing IDs and tables; PostgreSQL now assigns UUIDv7 during INSERT.
ALTER TABLE corporate.customers ALTER COLUMN id SET DEFAULT uuidv7();
ALTER TABLE corporate.registry_audit ALTER COLUMN event_id SET DEFAULT uuidv7();
