package ua.obs.corporate.audit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.google.protobuf.util.JsonFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.audit.api.v1.AuditEvent;
import ua.obs.messaging.AuditOutboxRelay;
import ua.obs.messaging.AuditOutboxStore;

class AuditOutboxIntegrationTest {
    static final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine");
    static final KafkaContainer broker = new KafkaContainer("apache/kafka-native:3.8.0");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static AuditTrail audit;
    static AuditOutboxStore store;
    static final AuditContext ACTOR = AuditContext.customer(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WEB");
    @BeforeAll static void start() throws Exception {
        database.start(); broker.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        DataSourceTransactionManager manager = new DataSourceTransactionManager(dataSource);
        tx = new TransactionTemplate(manager);
        jdbc.execute("CREATE SCHEMA corporate");
        jdbc.execute("CREATE TABLE corporate.business_change (id UUID PRIMARY KEY)");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V5__audit_outbox.sql")));
        store = new AuditOutboxStore(dataSource, manager, "corporate");
        audit = new AuditTrail(new AuditEventFactory("obs-corporate-service"), store);
    }
    @BeforeEach void clear() { jdbc.execute("TRUNCATE corporate.audit_outbox,corporate.business_change"); }
    @AfterAll static void stop() { broker.stop(); database.stop(); }
    @Test void sameTransactionCommitsAndRollsBackBothFacts() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO corporate.business_change VALUES (?)", id);
            success(id);
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(count("business_change")).isZero();
        assertThat(count("audit_outbox")).isZero();
        tx.executeWithoutResult(status -> { jdbc.update("INSERT INTO corporate.business_change VALUES (?)", id); success(id); });
        assertThat(count("business_change")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThatThrownBy(() -> success(UUID.randomUUID())).hasMessage("AUDIT_OUTBOX_REQUIRES_LOCAL_WRITABLE_TRANSACTION");
    }
    @Test void outboxFailurePreventsBusinessCommit() {
        jdbc.execute("ALTER TABLE corporate.audit_outbox ADD CONSTRAINT reject_all CHECK (false) NOT VALID");
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO corporate.business_change VALUES (?)", id); success(id);
            })).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(count("business_change")).isZero();
        } finally { jdbc.execute("ALTER TABLE corporate.audit_outbox DROP CONSTRAINT reject_all"); }
    }
    @Test void rejectsReadOnlyOrUnrelatedDataSourceTransaction() {
        TransactionTemplate readOnly = new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        assertThatThrownBy(() -> readOnly.executeWithoutResult(status -> success(UUID.randomUUID())))
                .hasMessage("AUDIT_OUTBOX_REQUIRES_LOCAL_WRITABLE_TRANSACTION");
        TransactionTemplate unrelated = new TransactionTemplate(new DataSourceTransactionManager(
                new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())));
        assertThatThrownBy(() -> unrelated.executeWithoutResult(status -> success(UUID.randomUUID())))
                .hasMessage("AUDIT_OUTBOX_REQUIRES_LOCAL_WRITABLE_TRANSACTION");
        assertThat(count("audit_outbox")).isZero();
    }
    @Test void failedAttemptSurvivesActualOuterRollback() {
        tx.executeWithoutResult(status -> {
            UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO corporate.business_change VALUES (?)", id); success(id);
            audit.failure(ACTOR, "CLIENT_REGISTERED", "CREATE", "CLIENT", id.toString(), "INVALID_REQUEST", true);
            status.setRollbackOnly();
        });
        assertThat(count("business_change")).isZero();
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT payload FROM corporate.audit_outbox", String.class)).contains("AUDIT_OUTCOME_DENIED");
    }
    @Test void retryRetainsIdentityPayloadAndSerializesEachPartitionKey() {
        tx.executeWithoutResult(status -> { success(UUID.randomUUID()); success(UUID.randomUUID()); });
        AuditOutboxStore.Delivery first = store.claim(100, 30000).getFirst();
        assertThat(store.claim(100, 30000)).isEmpty();
        store.retry(first);
        jdbc.update("UPDATE corporate.audit_outbox SET available_at=clock_timestamp()");
        AuditOutboxStore.Delivery repeated = store.claim(100, 30000).getFirst();
        assertThat(repeated.eventId()).isEqualTo(first.eventId());
        assertThat(repeated.payload()).isEqualTo(first.payload());
        assertThat(store.published(first)).isFalse();
        assertThat(store.published(repeated)).isTrue();
        assertThat(store.claim(100, 30000)).hasSize(1);
    }
    @Test void onlyCommittedOutcomeSuppressesOuterTransportFailure() {
        try (CorporateAuditScope scope = CorporateAuditScope.open(ACTOR)) {
            tx.executeWithoutResult(status -> { success(UUID.randomUUID()); status.setRollbackOnly(); });
            CorporateAuditScope.recordFailure(audit, ACTOR, "CLIENT_REGISTERED", "CREATE", null,
                    new ua.obs.corporate.domain.exception.RegistryProblem(ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST));
        }
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT payload FROM corporate.audit_outbox", String.class)).contains("AUDIT_OUTCOME_DENIED");
        clear();
        try (CorporateAuditScope scope = CorporateAuditScope.open(ACTOR)) {
            tx.executeWithoutResult(status -> success(UUID.randomUUID()));
            CorporateAuditScope.recordFailure(audit, ACTOR, "CLIENT_REGISTERED", "CREATE", null, new IllegalStateException("response mapping failed"));
        }
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT payload FROM corporate.audit_outbox", String.class)).contains("AUDIT_OUTCOME_SUCCESS");
    }
    @Test void publishesEachEventAsProtobufJsonAfterBrokerAcknowledgment() throws Exception {
        tx.executeWithoutResult(status -> { success(UUID.randomUUID()); success(UUID.randomUUID()); });
        org.springframework.boot.kafka.autoconfigure.KafkaProperties properties = new org.springframework.boot.kafka.autoconfigure.KafkaProperties();
        properties.setBootstrapServers(List.of(broker.getBootstrapServers()));
        DefaultKafkaProducerFactory<String, String> factory = new AuditConfiguration().auditKafkaProducerFactory(properties, 10000);
        KafkaTemplate<String, String> template = new KafkaTemplate<>(factory);
        try {
            new AuditOutboxRelay(store, template, 100, 10000).publishPending();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM corporate.audit_outbox WHERE state='PUBLISHED'", Long.class)).isEqualTo(2);
            Map<String, Object> config = new HashMap<>();
            config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBootstrapServers());
            config.put(ConsumerConfig.GROUP_ID_CONFIG, "audit-test-" + UUID.randomUUID());
            config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
            config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
            try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
                consumer.subscribe(List.of("obs.audit.events.v1"));
                Set<String> ids = new HashSet<>();
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (ids.size() < 2 && System.nanoTime() < deadline) {
                    for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
                        AuditEvent.Builder event = AuditEvent.newBuilder(); JsonFormat.parser().merge(record.value(), event);
                        assertThat(record.key()).isEqualTo(ACTOR.clientId().toString());
                        assertThat(event.getActor().getId()).isEqualTo(ACTOR.actorId());
                        assertThat(event.getAccess().getSessionId()).isEqualTo(ACTOR.sessionId());
                        assertThat(UUID.fromString(event.getEventId()).version()).isEqualTo(7);
                        ids.add(event.getEventId());
                    }
                }
                assertThat(ids).hasSize(2);
            }
        } finally { template.destroy(); factory.destroy(); }
    }
    @Test void brokerSendFailureKeepsPendingEvent() {
        tx.executeWithoutResult(status -> success(UUID.randomUUID()));
        @SuppressWarnings("unchecked") KafkaTemplate<String,String> template = mock(KafkaTemplate.class);
        when(template.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        new AuditOutboxRelay(store, template, 100, 1000).publishPending();
        assertThat(jdbc.queryForObject("SELECT state FROM corporate.audit_outbox", String.class)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT published_at FROM corporate.audit_outbox", Object.class)).isNull();
    }
    @Test void synchronousBrokerFailureDoesNotBlockForEveryRecordInBatch() {
        tx.executeWithoutResult(status -> {
            success(UUID.randomUUID());
            audit.success(ACTOR.withClient(UUID.randomUUID()), "CLIENT_REGISTERED", "CREATE", "CLIENT", UUID.randomUUID().toString(), 1L);
        });
        @SuppressWarnings("unchecked") KafkaTemplate<String,String> template = mock(KafkaTemplate.class);
        when(template.send(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("metadata unavailable"));
        new AuditOutboxRelay(store, template, 100, 1000).publishPending();
        verify(template, times(1)).send(anyString(), anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM corporate.audit_outbox WHERE state='PENDING'", Long.class)).isEqualTo(2);
    }
    static void success(UUID id) { audit.success(ACTOR, "CLIENT_REGISTERED", "CREATE", "CLIENT", id.toString(), 1L); }
    static long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM corporate." + table, Long.class); }
}
