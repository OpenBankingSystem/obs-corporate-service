package ua.obs.corporate.grpc;

import static org.assertj.core.api.Assertions.*;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.domain.model.ClientLogoImage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import ua.obs.corporate.infrastructure.persistence.ReceiptRekey;
import ua.obs.corporate.infrastructure.persistence.repository.MutationReceiptJpaRepository;
import ua.obs.corporate.infrastructure.security.CorporateCryptoProperties;
import ua.obs.corporate.infrastructure.security.CorporateKeys;
import ua.obs.corporate.infrastructure.security.ReceiptCipher;
import ua.obs.corporate.infrastructure.security.ReceiptKeyBindings;
import ua.obs.corporate.support.TestCredentials;
import ua.obs.corporate.support.TestDatabase;
import ua.obs.corporate.support.TestPki;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CorporateRegistryIntegrationTest {
    static final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine");
    static final TestPki pki;
    static {
        try { pki = new TestPki(); database.start(); }
        catch (Exception ex) { throw new ExceptionInInitializerError(ex); }
    }
    @DynamicPropertySource static void environment(DynamicPropertyRegistry p) {
        p.add("obs.audit.relay-enabled", () -> false);
        p.add("spring.datasource.url", database::getJdbcUrl);
        p.add("spring.datasource.username", database::getUsername);
        p.add("spring.datasource.password", database::getPassword);
        p.add("spring.grpc.server.port", () -> 0);
        p.add("spring.ssl.bundle.pem.corporate-server.keystore.certificate", () -> pki.writer.certificate().toString());
        p.add("spring.ssl.bundle.pem.corporate-server.keystore.private-key", () -> pki.writer.privateKey().toString());
        p.add("spring.ssl.bundle.pem.corporate-server.truststore.certificate", () -> pki.authority.toString());
        p.add("corporate.cursor-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        p.add("corporate.crypto.receipts.keys.next.algorithm", () -> "A256GCMSIV");
        p.add("corporate.crypto.receipts.keys.next.secret", () -> "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM=");
        p.add("corporate.workloads.readers", () -> "spiffe://corporate.test/writer,spiffe://corporate.test/reader");
        p.add("corporate.workloads.writers", () -> "spiffe://corporate.test/writer");
        p.add("management.otlp.metrics.export.enabled", () -> false);
        p.add("management.tracing.enabled", () -> false);
    }

    @Autowired GrpcServerLifecycle server;
    @Autowired TestDatabase sql;
    @Autowired MutationReceiptJpaRepository receipts;
    @Autowired PlatformTransactionManager transactions;
    @Autowired CorporateCryptoProperties crypto;
    @Autowired JdbcClient jdbc;
    @Autowired ReceiptKeyBindings bindings;
    @Autowired ua.obs.corporate.application.service.RegistryCommands registry;
    @Autowired ua.obs.corporate.application.service.RegistryQueries queries;
    @Autowired ua.obs.corporate.wire.ClientWireMapper mapper;
    @Autowired ua.obs.corporate.wire.WorkloadPermissions permissions;
    @Autowired ua.obs.corporate.application.service.ClientOnboarding onboarding;
    ManagedChannel channel;
    CorporateClientServiceGrpc.CorporateClientServiceBlockingStub client;
    @BeforeEach void prepare() throws Exception {
        sql.execute("TRUNCATE corporate.clients CASCADE");
        sql.execute("TRUNCATE corporate.mutation_receipts");
        sql.execute("TRUNCATE corporate.audit_outbox");
        channel = connect(pki.writer);
        client = CorporateClientServiceGrpc.newBlockingStub(channel).withDeadlineAfter(15, TimeUnit.SECONDS);
    }
    @AfterEach void disconnect() throws Exception { shutdown(channel); }
    @AfterAll static void release() throws Exception { database.stop(); pki.close(); }

    @Test void keyBindingsSurviveReplicaRestartsAndRejectWrongSecrets() {
        bindings.afterSingletonsInstantiated();
        CorporateKeys wrong = new CorporateKeys(crypto, Base64.getEncoder().encodeToString(new byte[32]), "",
                "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=");
        assertThatThrownBy(() -> new ReceiptKeyBindings(wrong, jdbc, transactions).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("registered ID");
    }

    @Test void rekeysEncryptedReceiptsInPlaceAndReplaysTheOriginalResponse() {
        RegisterClientRequest request = register("rotation", details(48));
        CorporateClient before = client.registerClient(request);
        String query = "SELECT response_version || '/' || response_algorithm || '/' || response_key_id "
                + "FROM corporate.mutation_receipts WHERE request_key = 'rotation'";
        assertThat(sql.scalar(query, String.class)).isEqualTo("2/A256GCM/v1");
        String ciphertext = "SELECT encode(response,'hex') FROM corporate.mutation_receipts WHERE request_key='rotation'";
        String first = sql.scalar(ciphertext, String.class);
        assertThat(first).isNotEqualTo(HexFormat.of().formatHex(before.toByteArray()));

        CorporateCryptoProperties.Ring rotated = new CorporateCryptoProperties.Ring("next", crypto.receipts().keys());
        CorporateKeys keys = new CorporateKeys(new CorporateCryptoProperties(null, null, rotated),
                Base64.getEncoder().encodeToString(new byte[32]), "", "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=");
        ReceiptRekey job = new ReceiptRekey(receipts, new ReceiptCipher(keys), transactions);
        job.run(null);
        assertThat(sql.scalar(query, String.class)).isEqualTo("2/A256GCMSIV/next");
        String second = sql.scalar(ciphertext, String.class);
        assertThat(second).isNotEqualTo(first);
        CorporateKeys missing = new CorporateKeys(new CorporateCryptoProperties(null, null, null),
                Base64.getEncoder().encodeToString(new byte[32]), "", "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=");
        assertThatThrownBy(() -> new ReceiptKeyBindings(missing, jdbc, transactions).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Missing key");
        job.run(null);
        assertThat(sql.scalar(ciphertext, String.class)).isEqualTo(second);
        assertThat(client.registerClient(request)).isEqualTo(before);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.clients", Long.class)).isOne();
    }

    @Test void kafkaRegistrationRecoversBothBusinessCommitsBeforeReply() throws Exception {
        String caller="spiffe://corporate.test/writer";
        String id=ua.obs.messaging.ReliableMessages.newId().toString(); RegisterClientRequest request=register(id,details(47));
        // A crash after REGISTER leaves a PENDING card and durable registration receipt.
        ua.obs.corporate.domain.model.Client pending=registry.register(caller,id,request.toByteArray(),mapper.details(request.getDetails()));
        ua.obs.corporate.messaging.OnboardingCommandHandler handler=new ua.obs.corporate.messaging.OnboardingCommandHandler(onboarding,mapper,permissions,caller);
        ua.obs.messaging.ReliableMessage command=new ua.obs.messaging.ReliableMessage(id,ua.obs.messaging.ReliableMessages.newId().toString(),id,"onboarding","corporate","CORPORATE_REGISTER_ACTIVE","COMMAND","");
        ua.obs.messaging.MessageResult activated=handler.handle(command,request.toByteArray());
        assertThat(activated.outcome()).isEqualTo("SUCCESS");
        CorporateClient card=CorporateClient.parseFrom(activated.body()); assertThat(card.getState()).isEqualTo(ClientState.CLIENT_STATE_ACTIVE);
        assertThat(card.getClientId()).isEqualTo(pending.id().toString()); assertThat(card.getRevision()).isEqualTo(2);
        // A crash after activation commit must also recover identical original response.
        assertThat(handler.handle(command,request.toByteArray()).body()).isEqualTo(activated.body());
        assertThat(sql.scalar("SELECT count(*) FROM corporate.clients",Long.class)).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.mutation_receipts",Long.class)).isEqualTo(2);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.registry_audit",Long.class)).isEqualTo(2);
    }

    @Test void kafkaRetryAfterDeploymentReplaysReceiptsRecordedByTheEarlierHandler() throws Exception {
        String caller="spiffe://corporate.test/writer";
        String id=ua.obs.messaging.ReliableMessages.newId().toString(); RegisterClientRequest request=register(id,details(44));
        // The earlier release committed both steps itself and crashed before the reply.
        ua.obs.corporate.domain.model.Client pending=registry.register(caller,id,request.toByteArray(),mapper.details(request.getDetails()));
        ChangeClientStateRequest legacy=ChangeClientStateRequest.newBuilder().setClientId(pending.id().toString())
                .setExpectedRevision(pending.revision()).setIdempotencyKey(id+"-activate").setState(ClientState.CLIENT_STATE_ACTIVE).build();
        ua.obs.corporate.domain.model.Client active=registry.changeState(caller,legacy.getIdempotencyKey(),legacy.toByteArray(),
                pending.id(),pending.revision(),ua.obs.corporate.domain.model.ClientState.ACTIVE);
        ua.obs.corporate.messaging.OnboardingCommandHandler handler=new ua.obs.corporate.messaging.OnboardingCommandHandler(onboarding,mapper,permissions,caller);
        ua.obs.messaging.ReliableMessage command=new ua.obs.messaging.ReliableMessage(id,ua.obs.messaging.ReliableMessages.newId().toString(),id,"onboarding","corporate","CORPORATE_REGISTER_ACTIVE","COMMAND","");
        ua.obs.messaging.MessageResult retried=handler.handle(command,request.toByteArray());
        assertThat(retried.outcome()).isEqualTo("SUCCESS");
        assertThat(CorporateClient.parseFrom(retried.body())).isEqualTo(mapper.client(active));
        assertThat(sql.scalar("SELECT count(*) FROM corporate.mutation_receipts",Long.class)).isEqualTo(2);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'outcome'='AUDIT_OUTCOME_DENIED'",Long.class)).isZero();
    }

    @Test void kafkaValidationAcceptsOnlyAnActiveCompany() throws Exception {
        String caller="spiffe://corporate.test/writer";
        ua.obs.corporate.messaging.OnboardingCommandHandler handler=new ua.obs.corporate.messaging.OnboardingCommandHandler(onboarding,mapper,permissions,caller);
        CorporateClient card=client.registerClient(register("validate", details(43)));
        String id=ua.obs.messaging.ReliableMessages.newId().toString();
        ua.obs.messaging.ReliableMessage command=new ua.obs.messaging.ReliableMessage(id,ua.obs.messaging.ReliableMessages.newId().toString(),id,"onboarding","corporate","CORPORATE_VALIDATE","COMMAND","");
        byte[] body=ReadClientRequest.newBuilder().setClientId(card.getClientId()).build().toByteArray();
        ua.obs.messaging.MessageResult pending=handler.handle(command,body);
        assertThat(pending.outcome()).isEqualTo("REJECTED");
        assertThat(new String(pending.body(),java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("COMPANY_NOT_ACTIVE");
        CorporateClient active=change(card,"validate-activate",ClientState.CLIENT_STATE_ACTIVE);
        ua.obs.messaging.MessageResult accepted=handler.handle(command,body);
        assertThat(accepted.outcome()).isEqualTo("SUCCESS");
        assertThat(CorporateClient.parseFrom(accepted.body())).isEqualTo(active);
    }

    @Test void storesCompleteCardWithoutPeopleAccountsOrDocuments() {
        ua.obs.corporate.api.v1.ClientDetails details = details(1).toBuilder().setLegalAddress(ua.obs.corporate.api.v1.ClientAddress.newBuilder().setCountryCode("UA").setCity("Київ").setStreet("Хрещатик").setBuilding("1"))
                .setPostalAddress(ua.obs.corporate.api.v1.ClientAddress.newBuilder().setCountryCode("UA").setFullAddress("Київ, а/с 12"))
                .setRegistration(StateRegistration.newBuilder().setNumber("registration-1").setDate(CivilDate.newBuilder().setYear(2020).setMonth(2).setDay(29)))
                .setTaxation(TaxRegistration.newBuilder().setTaxId("0000000001").setRegistrationNumber("tax-1"))
                .setPrimaryActivity(EconomicActivity.newBuilder().setCode("62.01").setName("Програмування"))
                .addAdditionalActivities(EconomicActivity.newBuilder().setCode("62.02").setName("Консультування")).build();
        CorporateClient result = client.registerClient(register("first", details));
        assertThat(UUID.fromString(result.getClientId()).version()).isEqualTo(7);
        assertThat(result.getState()).isEqualTo(ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_PENDING);
        assertThat(result.getRevision()).isEqualTo(1);
        assertThat(client.readClient(ReadClientRequest.newBuilder().setClientId(result.getClientId()).build())).isEqualTo(result);
        assertThat(result.getDetails().getRegistration().getDate().getDay()).isEqualTo(29);
        assertThat(result.getDetails().getAdditionalActivitiesCount()).isEqualTo(1);
        assertThat(sql.list("SELECT table_name FROM information_schema.tables WHERE table_schema = 'corporate'", String.class)).doesNotContain("users", "memberships", "accounts", "documents");
    }

    @Test void registersSoleProprietorWithTaxNumberAndFindsByScopedBankReference() {
        ua.obs.corporate.api.v1.ClientDetails data = details(2).toBuilder().setKind(ua.obs.corporate.api.v1.ClientKind.CLIENT_KIND_SOLE_PROPRIETOR)
                .setIdentifier(BusinessIdentifier.newBuilder().setCountryCode("UA").setScheme(IdentifierScheme.IDENTIFIER_SCHEME_TAX_NUMBER).setValue("0000000002")).build();
        CorporateClient card = client.registerClient(register("fop", data));
        CorporateClient found = client.locateBankClient(LocateBankClientRequest.newBuilder().setBankReference(data.getBankReference()).build());
        assertThat(found).isEqualTo(card);
        assertThat(found.getDetails().getIdentifier().getValue()).isEqualTo("0000000002");
    }

    @Test void replaysSameMutationAndRejectsChangedPayloadAndDuplicateIdentifiers() {
        RegisterClientRequest request = register("same", details(3)); CorporateClient first = client.registerClient(request);
        assertThat(client.registerClient(request)).isEqualTo(first);
        expect(Status.Code.FAILED_PRECONDITION, () -> client.registerClient(request.toBuilder().setDetails(details(3).toBuilder().setLegalName("Other")).build()));
        expect(Status.Code.ALREADY_EXISTS, () -> client.registerClient(register("other-key", details(3))));
        assertThat(sql.scalar("SELECT count(*) FROM corporate.clients", Long.class)).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.registry_audit", Long.class)).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'outcome'='AUDIT_OUTCOME_SUCCESS'", Long.class)).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'outcome'='AUDIT_OUTCOME_DENIED'", Long.class)).isEqualTo(2);
    }

    @Test void concurrentIdenticalRequestsCreateOneCardAndOneAuditEvent() throws Exception {
        RegisterClientRequest request = register("concurrent", details(4));
        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<CorporateClient>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) calls.add(() -> client.registerClient(request));
            List<Future<CorporateClient>> results = workers.invokeAll(calls); CorporateClient first = results.getFirst().get();
            for (Future<CorporateClient> result : results) assertThat(result.get()).isEqualTo(first);
        }
        assertThat(sql.scalar("SELECT count(*) FROM corporate.registry_audit", Long.class)).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox", Long.class)).isEqualTo(1);
    }

    @Test void fullReplacementClearsOptionalDataAndCannotOverwriteStaleRevision() {
        ua.obs.corporate.api.v1.ClientDetails original = details(5).toBuilder().setEmail("company@example.test")
                .setPrimaryActivity(EconomicActivity.newBuilder().setCode("62.01").setName("Software")).build();
        CorporateClient first = client.registerClient(register("create", original));
        ReplaceClientDetailsRequest replacement = ReplaceClientDetailsRequest.newBuilder().setIdempotencyKey("replace").setClientId(first.getClientId())
                .setExpectedRevision(1).setDetails(details(5).toBuilder().setLegalName("New legal name")).build();
        CorporateClient updated = client.replaceClientDetails(replacement);
        assertThat(updated.getRevision()).isEqualTo(2); assertThat(updated.getDetails().hasEmail()).isFalse();
        assertThat(updated.getDetails().hasPrimaryActivity()).isFalse();
        assertThat(client.replaceClientDetails(replacement)).isEqualTo(updated);
        expect(Status.Code.ABORTED, () -> client.replaceClientDetails(replacement.toBuilder().setIdempotencyKey("stale").build()));
        expect(Status.Code.FAILED_PRECONDITION, () -> client.replaceClientDetails(replacement.toBuilder().setIdempotencyKey("identity-change")
                .setExpectedRevision(2).setDetails(details(6)).build()));
    }

    @Test void concurrentUpdatesWithSameRevisionHaveOneWinner() throws Exception {
        CorporateClient card = client.registerClient(register("create", details(7)));
        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Status.Code>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String key = "update-" + i;
                calls.add(() -> {
                    try { client.replaceClientDetails(ReplaceClientDetailsRequest.newBuilder().setIdempotencyKey(key)
                            .setClientId(card.getClientId()).setExpectedRevision(1).setDetails(details(7).toBuilder().setShortName(key)).build()); return Status.Code.OK; }
                    catch (StatusRuntimeException ex) { return ex.getStatus().getCode(); }
                });
            }
            List<Future<Status.Code>> results = workers.invokeAll(calls);
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(Status.Code.OK, Status.Code.ABORTED);
        }
    }

    @Test void lifecycleCannotReopenClosedClient() {
        CorporateClient card = client.registerClient(register("create", details(8)));
        CorporateClient pending = card;
        expect(Status.Code.FAILED_PRECONDITION, () -> change(pending, "invalid", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_SUSPENDED));
        card = change(card, "activate", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_ACTIVE);
        card = change(card, "suspend", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_SUSPENDED);
        card = change(card, "resume", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_ACTIVE);
        CorporateClient closed = change(card, "close", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_CLOSED);
        assertThat(closed.hasClosedAt()).isTrue();
        expect(Status.Code.FAILED_PRECONDITION, () -> change(closed, "reopen", ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_ACTIVE));
    }

    @Test void noOpAndReadsCreateNoExtraAuditAndPayloadContainsOnlyTechnicalMetadata() {
        CorporateClient card = client.registerClient(register("audit-create", details(49)));
        CorporateClient unchanged = change(card, "audit-noop", ClientState.CLIENT_STATE_PENDING);
        assertThat(unchanged).isEqualTo(card);
        client.readClient(ReadClientRequest.newBuilder().setClientId(card.getClientId()).build());
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox", Long.class)).isEqualTo(1);
        String json = sql.scalar("SELECT payload FROM corporate.audit_outbox", String.class);
        ua.obs.audit.api.v1.AuditEvent.Builder event = ua.obs.audit.api.v1.AuditEvent.newBuilder();
        try { com.google.protobuf.util.JsonFormat.parser().merge(json, event); }
        catch (com.google.protobuf.InvalidProtocolBufferException failure) { throw new AssertionError(failure); }
        assertThat(event.getActor().getType()).isEqualTo(ua.obs.audit.api.v1.AuditActorType.AUDIT_ACTOR_TYPE_WORKLOAD);
        assertThat(event.getActor().getId()).isEqualTo("spiffe://corporate.test/writer");
        assertThat(event.getClientId()).isEqualTo(card.getClientId());
        assertThat(event.getResource().getRevision()).isEqualTo(1);
        assertThat(json).doesNotContain(card.getDetails().getLegalName(), card.getDetails().getIdentifier().getValue());
    }

    @Test void encryptedPaginationHasNoDuplicatesAndRejectsChangedFiltersOrCaller() throws Exception {
        for (int i = 10; i < 17; i++) client.registerClient(register("page-" + i, details(i)));
        BrowseClientsRequest request = BrowseClientsRequest.newBuilder().setPageSize(2).setKind(ua.obs.corporate.api.v1.ClientKind.CLIENT_KIND_LIMITED_LIABILITY).build();
        BrowseClientsResponse first = client.browseClients(request);
        assertThat(first.getNextPageToken()).isNotBlank();
        expect(Status.Code.INVALID_ARGUMENT, () -> client.browseClients(request.toBuilder().setPageToken(first.getNextPageToken())
                .setState(ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_ACTIVE).build()));
        ManagedChannel readerChannel = connect(pki.reader);
        try {
            CorporateClientServiceGrpc.CorporateClientServiceBlockingStub reader = CorporateClientServiceGrpc.newBlockingStub(readerChannel).withDeadlineAfter(5, TimeUnit.SECONDS);
            expect(Status.Code.INVALID_ARGUMENT, () -> reader.browseClients(request.toBuilder().setPageToken(first.getNextPageToken()).build()));
        } finally { shutdown(readerChannel); }
        Set<String> ids = new HashSet<>(); BrowseClientsResponse page = first;
        while (true) {
            for (CorporateClient client : page.getClientsList()) assertThat(ids.add(client.getClientId())).isTrue();
            if (page.getNextPageToken().isEmpty()) break;
            page = client.browseClients(request.toBuilder().setPageToken(page.getNextPageToken()).build());
        }
        assertThat(ids).hasSize(7);
    }

    @Test void invalidDateUnknownEnumMissingResidencyAndDuplicateActivitiesAreRejected() {
        expect(Status.Code.INVALID_ARGUMENT, () -> client.registerClient(register("date", details(20).toBuilder()
                .setRegistration(StateRegistration.newBuilder().setDate(CivilDate.newBuilder().setYear(2026).setMonth(2).setDay(30))).build())));
        expect(Status.Code.INVALID_ARGUMENT, () -> client.registerClient(register("enum", details(20).toBuilder().setKindValue(999).build())));
        expect(Status.Code.INVALID_ARGUMENT, () -> client.registerClient(register("resident", details(20).toBuilder().clearResident().build())));
        EconomicActivity.Builder activity = EconomicActivity.newBuilder().setCode("62.01").setName("Software");
        expect(Status.Code.INVALID_ARGUMENT, () -> client.registerClient(register("duplicate-economic-activity", details(20).toBuilder()
                .setPrimaryActivity(activity).addAdditionalActivities(activity).build())));
        assertThat(sql.scalar("SELECT count(*) FROM corporate.clients", Long.class)).isZero();
    }

    @Test void readerCannotWriteAndUnlistedWorkloadCannotRead() throws Exception {
        CorporateClient card = client.registerClient(register("create", details(30)));
        ManagedChannel reader = connect(pki.reader); ManagedChannel stranger = connect(pki.stranger);
        try {
            CorporateClientServiceGrpc.CorporateClientServiceBlockingStub readClient = CorporateClientServiceGrpc.newBlockingStub(reader).withDeadlineAfter(5, TimeUnit.SECONDS);
            assertThat(readClient.readClient(ReadClientRequest.newBuilder().setClientId(card.getClientId()).build())).isEqualTo(card);
            expect(Status.Code.PERMISSION_DENIED, () -> readClient.registerClient(register("denied", details(31))));
            CorporateClientServiceGrpc.CorporateClientServiceBlockingStub deniedClient = CorporateClientServiceGrpc.newBlockingStub(stranger).withDeadlineAfter(5, TimeUnit.SECONDS);
            expect(Status.Code.PERMISSION_DENIED, () -> deniedClient.readClient(ReadClientRequest.newBuilder().setClientId(card.getClientId()).build()));
        } finally { shutdown(reader); shutdown(stranger); }
    }

    @Test void missingClientCertificateCannotReachRegistry() throws Exception {
        ManagedChannel insecureIdentity = NettyChannelBuilder.forAddress("localhost", server.getPort())
                .sslContext(GrpcSslContexts.forClient().trustManager(pki.authority.toFile()).build()).build();
        try {
            CorporateClientServiceGrpc.CorporateClientServiceBlockingStub stub = CorporateClientServiceGrpc.newBlockingStub(insecureIdentity).withDeadlineAfter(3, TimeUnit.SECONDS);
            assertThatThrownBy(() -> stub.browseClients(BrowseClientsRequest.getDefaultInstance())).isInstanceOf(StatusRuntimeException.class);
        } finally { shutdown(insecureIdentity); }
    }


    @Test void postgresGeneratesClientAndAuditUuidVersionSeven() {
        CorporateClient card = client.registerClient(register("db-uuid", details(45)));
        assertThat(UUID.fromString(card.getClientId()).version()).isEqualTo(7);
        assertThat(sql.scalar("SELECT column_default FROM information_schema.columns WHERE table_schema='corporate' AND table_name='clients' AND column_name='client_id'", String.class)).isEqualTo("uuidv7()");
        assertThat(sql.scalar("SELECT column_default FROM information_schema.columns WHERE table_schema='corporate' AND table_name='registry_audit' AND column_name='event_id'", String.class)).isEqualTo("uuidv7()");
        assertThat(sql.scalar("SELECT count(*) FROM corporate.registry_audit WHERE uuid_extract_version(event_id)=7", Long.class)).isEqualTo(1);
    }
    @Test void replacesExistingRelationsAndSwitchesPrimaryActivityWithJpa() {
        ua.obs.corporate.api.v1.ClientDetails before = details(46).toBuilder()
                .setLegalAddress(ua.obs.corporate.api.v1.ClientAddress.newBuilder().setCountryCode("UA").setCity("Київ"))
                .setPrimaryActivity(EconomicActivity.newBuilder().setCode("A").setName("Перша"))
                .addAdditionalActivities(EconomicActivity.newBuilder().setCode("B").setName("Друга")).build();
        CorporateClient card = client.registerClient(register("relations", before));
        ua.obs.corporate.api.v1.ClientDetails after = before.toBuilder().setLegalAddress(ua.obs.corporate.api.v1.ClientAddress.newBuilder().setCountryCode("UA").setCity("Львів"))
                .setPrimaryActivity(EconomicActivity.newBuilder().setCode("B").setName("Друга оновлена"))
                .clearAdditionalActivities().addAdditionalActivities(EconomicActivity.newBuilder().setCode("A").setName("Перша оновлена")).build();
        CorporateClient result = client.replaceClientDetails(ReplaceClientDetailsRequest.newBuilder().setClientId(card.getClientId())
                .setIdempotencyKey("replace-relations").setExpectedRevision(1).setDetails(after).build());
        assertThat(result.getRevision()).isEqualTo(2);
        assertThat(result.getDetails().getLegalAddress().getCity()).isEqualTo("Львів");
        assertThat(result.getDetails().getPrimaryActivity().getCode()).isEqualTo("B");
        assertThat(result.getDetails().getAdditionalActivities(0).getName()).isEqualTo("Перша оновлена");
    }
    @Test void delegatedWorkloadCannotAlsoHaveSystemPrivileges() {
        String peer = "spiffe://corporate.test/delegate";
        assertThatThrownBy(() -> new ua.obs.corporate.wire.WorkloadPermissions(Set.of(peer), Set.of(), Set.of(peer)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ua.obs.corporate.wire.WorkloadPermissions(Set.of(), Set.of(peer), Set.of(peer)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void logoMetadataTravelsWithTheCardAndSurvivesDetailsReplacement() {
        String caller = "spiffe://corporate.test/writer";
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13};
        CorporateClient card = client.registerClient(register("logo-card", details(48)));
        UUID id = UUID.fromString(card.getClientId());
        ClientLogoImage image = ClientLogoImage.of("image/png", png);
        ua.obs.corporate.domain.model.Client updated = registry.replaceLogo(caller, "logo", new byte[]{1}, id, 1, image);
        assertThat(updated.revision()).isEqualTo(2);
        assertThat(registry.replaceLogo(caller, "logo", new byte[]{1}, id, 1, image)).isEqualTo(updated);
        assertThat(queries.logo(id)).isEqualTo(image);
        CorporateClient read = client.readClient(ReadClientRequest.newBuilder().setClientId(card.getClientId()).build());
        assertThat(read.getLogo().getMediaType()).isEqualTo("image/png");
        assertThat(read.getLogo().getSize()).isEqualTo(png.length);
        assertThat(read.getLogo().getDigest()).isEqualTo(image.metadata().digest());
        CorporateClient replaced = client.replaceClientDetails(ReplaceClientDetailsRequest.newBuilder().setIdempotencyKey("logo-details")
                .setClientId(card.getClientId()).setExpectedRevision(2).setDetails(details(48).toBuilder().setShortName("Логотип")).build());
        assertThat(replaced.getLogo()).isEqualTo(read.getLogo());
        assertThat(sql.scalar("SELECT count(*) FROM corporate.registry_audit WHERE action='REPLACE_LOGO'", Long.class)).isEqualTo(1);
    }

    private CorporateClient change(CorporateClient card, String key, ua.obs.corporate.api.v1.ClientState state) {
        return client.changeClientState(ChangeClientStateRequest.newBuilder().setIdempotencyKey(key).setClientId(card.getClientId())
                .setExpectedRevision(card.getRevision()).setState(state).build());
    }
    private static ua.obs.corporate.api.v1.ClientDetails details(int n) {
        return ua.obs.corporate.api.v1.ClientDetails.newBuilder().setKind(ua.obs.corporate.api.v1.ClientKind.CLIENT_KIND_LIMITED_LIABILITY).setLegalName("ТОВ Приклад " + n)
                .setResident(true).setIdentifier(BusinessIdentifier.newBuilder().setCountryCode("UA").setScheme(IdentifierScheme.IDENTIFIER_SCHEME_EDRPOU)
                        .setValue(String.format(Locale.ROOT, "%08d", n)))
                .setBankReference(BankClientReference.newBuilder().setProviderCode("test-bank").setBankClientId("bank-" + n)).build();
    }
    private static RegisterClientRequest register(String key, ua.obs.corporate.api.v1.ClientDetails details) {
        return RegisterClientRequest.newBuilder().setIdempotencyKey(key).setDetails(details).build();
    }
    private static void expect(Status.Code code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(StatusRuntimeException.class, ex -> assertThat(ex.getStatus().getCode()).isEqualTo(code));
    }
    private ManagedChannel connect(TestCredentials credentials) throws Exception {
        return NettyChannelBuilder.forAddress("localhost", server.getPort()).sslContext(GrpcSslContexts.forClient()
                .trustManager(pki.authority.toFile()).keyManager(credentials.certificate().toFile(), credentials.privateKey().toFile()).build()).build();
    }
    private static void shutdown(ManagedChannel connection) throws InterruptedException { connection.shutdownNow().awaitTermination(5, TimeUnit.SECONDS); }
}
