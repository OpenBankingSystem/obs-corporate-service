package ua.obs.corporate.infrastructure.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class ClientTerminologyMigrationTest {
    @Test
    void upgradesExistingRegistryWithoutLosingDataOrUuidDefaults() throws Exception {
        try (PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            migration(database, "2").migrate();
            sql(database, """
                    INSERT INTO corporate.customers
                    (id, kind, legal_name, country_code, identifier_scheme, identifier_value,
                     provider_code, bank_customer_id, resident, state, created_at, updated_at)
                    VALUES ('01960000-0000-7000-8000-000000000001', 'LIMITED_LIABILITY', 'Migration example',
                     'UA', 'EDRPOU', '12345678', 'BANK', 'client-1', true, 'ACTIVE', now(), now());
                    INSERT INTO corporate.customer_addresses (customer_id, address_type, country_code, city)
                    VALUES ('01960000-0000-7000-8000-000000000001', 'LEGAL', 'UA', 'Kyiv');
                    INSERT INTO corporate.customer_activities (customer_id, code, name, is_primary)
                    VALUES ('01960000-0000-7000-8000-000000000001', '62.01', 'Software', true);
                    INSERT INTO corporate.registry_audit (customer_id, caller, action, revision, occurred_at)
                    VALUES ('01960000-0000-7000-8000-000000000001', 'bank', 'REGISTER', 1, now());
                    INSERT INTO corporate.mutation_receipts VALUES ('bank', 'REGISTER', 'key-1',
                     decode(repeat('00', 32), 'hex'), decode('0102', 'hex'), now());
                    """);
            migration(database, "3").migrate();
            assertThat(sql(database, """
                    SELECT c.client_id, c.bank_client_id, a.city, e.code, r.action
                    FROM corporate.clients c
                    JOIN corporate.client_addresses a USING (client_id)
                    JOIN corporate.client_activities e USING (client_id)
                    JOIN corporate.registry_audit r USING (client_id);
                    """)).isEqualTo("01960000-0000-7000-8000-000000000001|client-1|Kyiv|62.01|REGISTER");
            assertThat(sql(database, "SELECT encode(response, 'hex') FROM corporate.mutation_receipts"))
                    .isEqualTo("0102");
            assertThat(sql(database, """
                    SELECT count(*) FROM information_schema.columns WHERE table_schema='corporate'
                    AND ((table_name='clients' AND column_name='client_id')
                      OR (table_name='registry_audit' AND column_name='event_id')) AND column_default='uuidv7()';
                    """)).isEqualTo("2");
            assertThat(sql(database, "SELECT count(*) FROM pg_constraint WHERE connamespace='corporate'::regnamespace AND conname LIKE '%customer%'"))
                    .isEqualTo("0");
            // UUID defaults and foreign keys must still work after the rename.
            assertThat(sql(database, """
                    INSERT INTO corporate.clients
                    (kind, legal_name, country_code, identifier_scheme, identifier_value,
                     provider_code, bank_client_id, resident, state, created_at, updated_at)
                    VALUES ('LIMITED_LIABILITY', 'New example', 'UA', 'EDRPOU', '87654321',
                     'BANK', 'client-2', true, 'PENDING', now(), now())
                    RETURNING uuid_extract_version(client_id);
                    """)).isEqualTo("7");

            migration(database, "8").migrate();
            assertThat(sql(database, """
                    SELECT response_version, encode(response, 'hex')
                    FROM corporate.mutation_receipts WHERE request_key='key-1'
                    """)).isEqualTo("1|0102");
            Container.ExecResult plaintext = database.execInContainer("psql", "-U", database.getUsername(),
                    "-d", database.getDatabaseName(), "-v", "ON_ERROR_STOP=1", "-c",
                    "UPDATE corporate.mutation_receipts SET response = decode('0000', 'hex')");
            assertThat(plaintext.getExitCode()).isNotZero();
            assertThat(plaintext.getStderr()).contains("receipt_encrypted");
        }
    }

    private Flyway migration(PostgreSQLContainer database, String version) {
        return Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .schemas("corporate").defaultSchema("corporate").target(version).load();
    }

    private String sql(PostgreSQLContainer database, String statement) throws Exception {
        Container.ExecResult result = database.execInContainer("psql", "-U", database.getUsername(), "-d", database.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-qAt", "-c", statement);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        return result.getStdout().strip();
    }
}
