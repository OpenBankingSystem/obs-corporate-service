-- Preserve existing rows and UUID defaults; V1/V2 remain unchanged for Flyway checksums.
ALTER TABLE corporate.customers RENAME TO clients;
ALTER TABLE corporate.clients RENAME COLUMN id TO client_id;
ALTER TABLE corporate.clients RENAME COLUMN bank_customer_id TO bank_client_id;
ALTER TABLE corporate.customer_addresses RENAME TO client_addresses;
ALTER TABLE corporate.client_addresses RENAME COLUMN customer_id TO client_id;
ALTER TABLE corporate.customer_activities RENAME TO client_activities;
ALTER TABLE corporate.client_activities RENAME COLUMN customer_id TO client_id;
ALTER TABLE corporate.registry_audit RENAME COLUMN customer_id TO client_id;

-- Rename constraints (including their backing indexes) without rebuilding data.
DO $$
DECLARE item record;
BEGIN
    FOR item IN
        SELECT c.conrelid::regclass AS relation, c.conname
        FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
        WHERE n.nspname = 'corporate' AND c.conname LIKE '%customer%'
    LOOP
        EXECUTE format('ALTER TABLE %s RENAME CONSTRAINT %I TO %I',
            item.relation, item.conname, replace(item.conname, 'customer', 'client'));
    END LOOP;
    FOR item IN
        SELECT indexname FROM pg_indexes
        WHERE schemaname = 'corporate' AND indexname LIKE '%customer%'
    LOOP
        EXECUTE format('ALTER INDEX corporate.%I RENAME TO %I',
            item.indexname, replace(item.indexname, 'customer', 'client'));
    END LOOP;
END $$;
