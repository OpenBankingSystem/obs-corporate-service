package ua.obs.corporate.web;

import ua.obs.corporate.domain.model.BusinessIdentifierScheme;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientIdentifier;
import ua.obs.corporate.domain.model.ClientKind;
import static org.assertj.core.api.Assertions.*;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import io.netty.handler.ssl.ClientAuth;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.service.RegistryCommands;
import ua.obs.corporate.application.service.RegistryQueries;
import ua.obs.corporate.application.reference.ClientReferences;
import ua.obs.corporate.infrastructure.integration.authwire.*;
import ua.obs.corporate.support.TestDatabase;
import ua.obs.corporate.support.TestPki;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class CorporateHttpIntegrationTest {
    static final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine");
    static final String CLIENT = "019d0100-0000-7000-8000-000000000001";
    static final String BANK = "019d0100-0000-7000-8000-000000000002";
    static final String LIMITED = "019d0100-0000-7000-8000-000000000003";
    static final String SESSION = "019d0100-0000-7000-8000-000000000004";
    static final String PROFILE = "019d0100-0000-7000-8000-000000000005";
    static volatile String company;
    static volatile boolean deny, unavailable, policyUnavailable, membershipRevoked, membershipUnavailable, adminRevoked;
    static volatile String mismatchedMembership;
    static volatile Set<String> clientGrants = Set.of("CORPORATE_DETAILS_READ/READ");
    static final String STAFF = "019d0100-0000-7000-8000-000000000006";
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R', 1, 2, 3};
    static final TestPki pki;
    static final Server clientAuth, bankAuth;
    static {
        try {
            pki = new TestPki(); database.start(); clientAuth = dependency(false); bankAuth = dependency(true);
        } catch (Exception ex) { throw new ExceptionInInitializerError(ex); }
    }
    static Server dependency(boolean bank) throws Exception {
        return NettyServerBuilder.forPort(0).sslContext(GrpcSslContexts.forServer(pki.writer.certificate().toFile(), pki.writer.privateKey().toFile())
                .trustManager(pki.authority.toFile()).clientAuth(ClientAuth.REQUIRE).build())
                .addService(new AccessContextServiceGrpc.AccessContextServiceImplBase() {
                    @Override public void resolveAccessContext(ResolveAccessContextRequest r, StreamObserver<ResolveAccessContextResponse> out) {
                        if (unavailable) { out.onError(Status.UNAVAILABLE.asRuntimeException()); return; }
                        String audience = bank ? "obs-bank-corporate-api" : "obs-corporate-api";
                        boolean valid = bank ? Set.of("bank", "limited", "staff").contains(r.getAccessToken()) : r.getAccessToken().equals("client");
                        if (!audience.equals(r.getExpectedAudience()) || !valid) { out.onError(Status.UNAUTHENTICATED.asRuntimeException()); return; }
                        ResolveAccessContextResponse.Builder b = ResolveAccessContextResponse.newBuilder().setUserId(bank ? (r.getAccessToken().equals("limited") ? LIMITED : r.getAccessToken().equals("staff") ? STAFF : BANK) : CLIENT).setSessionId(SESSION);
                        if (!bank) b.setProfileId(PROFILE).setLegalEntityId(company);
                        out.onNext(b.build()); out.onCompleted();
                    }
                }).addService(new CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceImplBase() {
                    @Override public void resolveProfileAccess(ResolveProfileAccessRequest r, StreamObserver<ResolveProfileAccessResponse> out) {
                        if (membershipUnavailable) { out.onError(Status.UNAVAILABLE.asRuntimeException()); return; }
                        ResolveProfileAccessResponse.Builder result = ResolveProfileAccessResponse.newBuilder();
                        if (!bank && !membershipRevoked && r.getUserId().equals(CLIENT) && r.getProfileId().equals(PROFILE)) {
                            result.setAllowed(true).setUserId("user".equals(mismatchedMembership) ? STAFF : CLIENT)
                                    .setProfileId("profile".equals(mismatchedMembership) ? SESSION : PROFILE)
                                    .setLegalEntityId("company".equals(mismatchedMembership) ? SESSION : company);
                        }
                        out.onNext(result.build()); out.onCompleted();
                    }
                    @Override public void checkProfilePermission(CheckProfilePermissionRequest r, StreamObserver<CheckProfilePermissionResponse> out) {
                        if (unavailable || policyUnavailable) { out.onError(Status.UNAVAILABLE.asRuntimeException()); return; }
                        if (bank && r.getFeatureCode().equals("CORPORATE_BANK_ADMIN")) {
                            boolean admin = !deny && !adminRevoked && r.getAction().equals("ACCESS")
                                    && r.getResourceType().equals("CORPORATE_REGISTRY") && r.getResourceId().equals("corporate")
                                    && Set.of(BANK, LIMITED).contains(r.getUserId());
                            out.onNext(CheckProfilePermissionResponse.newBuilder().setAllowed(admin).build()); out.onCompleted(); return;
                        }
                        boolean allowed = !deny && (bank ? (r.getUserId().equals(BANK) || r.getUserId().equals(STAFF) ||
                                (r.getUserId().equals(LIMITED) && r.getFeatureCode().equals("CORPORATE_CLIENT_READ") && r.getLegalEntityId().equals(company))) :
                                r.getUserId().equals(CLIENT) && r.getProfileId().equals(PROFILE) && r.getLegalEntityId().equals(company)
                                        && clientGrants.contains(r.getFeatureCode() + "/" + r.getAction()));
                        out.onNext(CheckProfilePermissionResponse.newBuilder().setAllowed(allowed).build()); out.onCompleted();
                    }
                }).build().start();
    }
    @DynamicPropertySource static void environment(DynamicPropertyRegistry p) {
        p.add("obs.audit.relay-enabled", () -> false);
        p.add("spring.datasource.url", database::getJdbcUrl); p.add("spring.datasource.username", database::getUsername); p.add("spring.datasource.password", database::getPassword);
        p.add("spring.grpc.server.port", () -> 0);
        p.add("corporate.workloads.delegated-readers", () -> "spiffe://corporate.test/reader");
        p.add("corporate.workloads.readers", () -> "spiffe://corporate.test/writer");
        p.add("corporate.workloads.writers", () -> "spiffe://corporate.test/writer");
        p.add("spring.ssl.bundle.pem.corporate-server.keystore.certificate", () -> pki.writer.certificate().toString());
        p.add("spring.ssl.bundle.pem.corporate-server.keystore.private-key", () -> pki.writer.privateKey().toString());
        p.add("spring.ssl.bundle.pem.corporate-server.truststore.certificate", () -> pki.authority.toString());
        p.add("corporate.cursor-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        p.add("corporate.http.reference-key", () -> "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
        p.add("corporate.http.dependencies.client-auth", () -> "localhost:" + clientAuth.getPort());
        p.add("corporate.http.dependencies.client-permissions", () -> "localhost:" + clientAuth.getPort());
        p.add("corporate.http.dependencies.bank-auth", () -> "localhost:" + bankAuth.getPort());
        p.add("corporate.http.dependencies.bank-permissions", () -> "localhost:" + bankAuth.getPort());
        p.add("corporate.http.dependencies.certificate", () -> pki.reader.certificate().toString());
        p.add("corporate.http.dependencies.private-key", () -> pki.reader.privateKey().toString());
        p.add("corporate.http.dependencies.ca", () -> pki.authority.toString());
        p.add("management.otlp.metrics.export.enabled", () -> false); p.add("management.tracing.enabled", () -> false);
    }
    @Autowired org.springframework.grpc.server.lifecycle.GrpcServerLifecycle grpcServer;
    @LocalServerPort int port;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    ua.obs.corporate.domain.repository.ClientReader store;
    @Autowired RegistryCommands registry;
    @Autowired RegistryQueries queries;
    @Autowired TestDatabase sql;
    @Autowired ObjectMapper json;
    @Autowired ClientReferences references;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    String reference, foreign;
    @BeforeEach void prepare() {
        deny = unavailable = policyUnavailable = membershipRevoked = membershipUnavailable = adminRevoked = false;
        mismatchedMembership = null;
        clientGrants = Set.of("CORPORATE_DETAILS_READ/READ");
        sql.execute("TRUNCATE corporate.clients CASCADE"); sql.execute("TRUNCATE corporate.mutation_receipts");
        sql.execute("TRUNCATE corporate.audit_outbox");
        company = seed(1); foreign = seed(2); reference = references.encode(UUID.fromString(company));
    }
    String seed(int n) {
        ClientDetails details = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ Компанія " + n, null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "0000000" + n), new ClientBankReference("bank", "internal-bank-" + n),
                true, "internal-type", "office@example.test", null, null, null, null, null, null, List.of());
        return registry.register("spiffe://corporate.test/writer", "seed" + n, new byte[]{(byte)n}, details).id().toString();
    }
    @AfterAll static void release() throws Exception { clientAuth.shutdownNow(); bankAuth.shutdownNow(); database.stop(); pki.close(); }
    HttpResponse<String> get(String path, String token) throws Exception { return request("GET", path, token, null, null); }
    HttpResponse<String> request(String method, String path, String token, String body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (key != null) b.header("Idempotency-Key", key);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) b.header("Content-Type", "application/json");
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> upload(String path, String token, String contentType, byte[] body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).header("Content-Type", contentType);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (key != null) b.header("Idempotency-Key", key);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<byte[]> image(String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token).header("Accept", "image/*").GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }
    long audited(String action, String outcome) {
        return sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'action'='" + action
                + "' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_" + outcome + "'", Long.class);
    }
    String bankPath() { return "/api/bank/v1/corporate/clients/" + reference; }
    @Test void webAndMobileReadOnlySelectedCompanyAndHideInternalFields() throws Exception {
        for (String channel : List.of("web", "mobile")) {
            HttpResponse<String> result = get("/api/" + channel + "/v1/corporate/current", "client");
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(result.body()).contains("ТОВ Компанія 1").doesNotContain("ТОВ Компанія 2", company, foreign, "bankReference", "bankTypeCode", "internal-bank", "revision");
            assertThat(result.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
            assertThat(get("/api/" + channel + "/v1/corporate/current/summary", "client").body()).doesNotContain("identifier", "taxation");
            assertThat(get("/api/" + channel + "/v1/corporate/current/contacts", "client").statusCode()).isEqualTo(200);
            assertThat(get("/api/" + channel + "/v1/corporate/current/registration", "client").statusCode()).isEqualTo(200);
            assertThat(get("/api/" + channel + "/v1/corporate/current/economic-activities", "client").statusCode()).isEqualTo(200);
        }
    }
    @Test void clientChannelsCannotReplaceTheWholeCard() throws Exception {
        assertThat(get("/api/web/v1/corporate/current/unknown", "client").statusCode()).isEqualTo(404);
        HttpResponse<String> result = request("PUT", "/api/web/v1/corporate/current", "client", "{}", "write");
        assertThat(result.statusCode()).isEqualTo(405);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
    }
    @Test void tokensCannotCrossClientAndBankBoundaries() throws Exception {
        assertThat(get(bankPath(), "client").statusCode()).isEqualTo(401);
        assertThat(get("/api/web/v1/corporate/current", "bank").statusCode()).isEqualTo(401);
        assertThat(get(bankPath(), null).statusCode()).isEqualTo(401);
        assertThat(get("/api/web/v1/corporate/current", "revoked").statusCode()).isEqualTo(401);
        assertThat(get("/actuator/health/liveness", null).statusCode()).isEqualTo(200);
    }
    @Test void permissionsAreRecheckedAndDependencyFailuresFailClosed() throws Exception {
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(200);
        deny = true;
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(403);
        assertThat(request("PUT", bankPath()+"/state", "bank", "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}", "denied").statusCode()).isEqualTo(403);
        deny = false; policyUnavailable = true;
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(503);
        assertThat(request("PUT", bankPath()+"/state", "bank", "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}", "policy-outage").statusCode()).isEqualTo(503);
        unavailable = true;
        assertThat(get(bankPath(), "bank").statusCode()).isEqualTo(503);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
    }
    @Test void scopedManagerCannotBrowseAllOrReadForeignClientOrWrite() throws Exception {
        assertThat(get(bankPath(), "limited").statusCode()).isEqualTo(200);
        assertThat(get("/api/bank/v1/corporate/clients", "limited").statusCode()).isEqualTo(403);
        String other = "/api/bank/v1/corporate/clients/" + references.encode(UUID.fromString(foreign));
        assertThat(get(other, "limited").statusCode()).isEqualTo(403);
        assertThat(request("PUT", bankPath()+"/state", "limited", "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}", "denied").statusCode()).isEqualTo(403);
    }
    @Test void bankListUsesOpaqueReferencesAndPagination() throws Exception {
        HttpResponse<String> first = get("/api/bank/v1/corporate/clients?pageSize=1", "bank");
        assertThat(first.statusCode()).isEqualTo(200); assertThat(first.body()).doesNotContain(company, foreign);
        JsonNode tree = json.readTree(first.body());
        String ref = tree.get("clients").get(0).get("clientRef").asText();
        assertThat(get("/api/bank/v1/corporate/clients/" + ref, "bank").statusCode()).isEqualTo(200);
        String cursor = tree.get("nextPageToken").asText();
        assertThat(cursor).isNotBlank();
        HttpResponse<String> next = get("/api/bank/v1/corporate/clients?pageSize=1&pageToken="+cursor, "bank");
        assertThat(next.statusCode()).isEqualTo(200);
        assertThat(json.readTree(next.body()).get("nextPageToken").asText()).isEmpty();
        assertThat(get("/api/bank/v1/corporate/clients/"+company, "bank").statusCode()).isEqualTo(400);
        String tampered = reference.substring(0, 15)+(reference.charAt(15)=='A' ? 'B' : 'A')+reference.substring(16);
        assertThat(get("/api/bank/v1/corporate/clients/"+tampered, "bank").statusCode()).isEqualTo(400);
    }
    @Test void managerChangesAreIdempotentVersionedAndAuditedByVerifiedActor() throws Exception {
        String body = "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}";
        HttpResponse<String> first = request("PUT", bankPath()+"/state", "bank", body, "activate");
        assertThat(first.statusCode()).isEqualTo(200);
        HttpResponse<String> replay = request("PUT", bankPath()+"/state", "bank", body, "activate");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(json.readTree(replay.body()).get("revision").asLong()).isEqualTo(2);
        assertThat(request("PUT", bankPath()+"/state", "bank", body, "stale").statusCode()).isEqualTo(409);
        assertThat(request("PUT", bankPath()+"/state", "bank", body.replace("ACTIVE", "CLOSED"), "activate").statusCode()).isEqualTo(409);
        assertThat(sql.scalar("SELECT caller FROM corporate.registry_audit WHERE action='CHANGE_STATE'", String.class)).isEqualTo("http:bank:"+BANK);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'action'='CLIENT_STATE_CHANGED' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_SUCCESS'", Long.class)).isEqualTo(1);
        String payload = sql.scalar("SELECT payload FROM corporate.audit_outbox WHERE payload::jsonb->>'action'='CLIENT_STATE_CHANGED' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_SUCCESS'", String.class);
        ua.obs.audit.api.v1.AuditEvent.Builder event = ua.obs.audit.api.v1.AuditEvent.newBuilder();
        com.google.protobuf.util.JsonFormat.parser().merge(payload, event);
        assertThat(event.getActor().getType()).isEqualTo(ua.obs.audit.api.v1.AuditActorType.AUDIT_ACTOR_TYPE_EMPLOYEE);
        assertThat(event.getActor().getId()).isEqualTo(BANK);
        assertThat(event.getAccess().getSessionId()).isEqualTo(SESSION);
        assertThat(event.getClientId()).isEqualTo(company);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox WHERE payload::jsonb->>'action'='CLIENT_STATE_CHANGED' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_DENIED'", Long.class)).isEqualTo(2);
    }
    @Test void managerCanReplaceMutableDetailsButCannotInjectIdentityFields() throws Exception {
        String details = "{\"legalName\":\"Оновлена назва\",\"resident\":true,\"additionalActivities\":[]}";
        String body = "{\"expectedRevision\":1,\"details\":"+details+"}";
        assertThat(request("PUT", bankPath()+"/details", "bank", body.replace("\"resident\"", "\"kind\":\"SOLE_PROPRIETOR\",\"resident\""), "injection").statusCode()).isEqualTo(400);
        assertThat(request("PUT", bankPath()+"/details", "bank", body.replace("\"resident\":true,", ""), "missing").statusCode()).isEqualTo(400);
        assertThat(request("PUT", bankPath()+"/details", "bank", body, null).statusCode()).isEqualTo(400);
        assertThat(request("PUT", bankPath()+"/details", "bank", body.replace("Оновлена назва", "bad\\u0000name"), "nul").statusCode()).isEqualTo(400);
        HttpResponse<String> result = request("PUT", bankPath()+"/details", "bank", body, "replace");
        assertThat(result.statusCode()).isEqualTo(200);
        Client stored = queries.read(UUID.fromString(company));
        assertThat(stored.details().legalName()).isEqualTo("Оновлена назва");
        assertThat(stored.details().email()).isNull();
        assertThat(stored.details().bankReference().bankClientId()).isEqualTo("internal-bank-1");
        assertThat(request("PUT", bankPath()+"/details", "bank", body, "replace").statusCode()).isEqualTo(200);
    }
    @Test void validationAndAuthenticationRefusalsAreAuditedBeforeBusinessInvocation() throws Exception {
        long before = sql.scalar("SELECT count(*) FROM corporate.audit_outbox", Long.class);
        assertThat(request("PUT", bankPath()+"/state", "bank", "{\"expectedRevision\":0,\"state\":\"ACTIVE\"}", "invalid-body").statusCode()).isEqualTo(400);
        assertThat(request("PUT", bankPath()+"/state", null, "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}", "no-identity").statusCode()).isEqualTo(401);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.audit_outbox", Long.class)).isEqualTo(before + 2);
        List<String> payloads = sql.list("SELECT payload FROM corporate.audit_outbox WHERE payload::jsonb->>'outcome'='AUDIT_OUTCOME_DENIED'", String.class);
        assertThat(payloads).hasSize(2);
        assertThat(payloads).anySatisfy(payload -> {
            assertThat(payload).contains("AUDIT_ACTOR_TYPE_EMPLOYEE", "INVALID_REQUEST", BANK, SESSION);
        }).anySatisfy(payload -> assertThat(payload).contains("AUDIT_ACTOR_TYPE_ANONYMOUS", "AUTHENTICATION_REQUIRED"));
    }
    @Test void membershipIsCheckedFreshAndBoundToAllThreeIdentifiers() throws Exception {
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(200);
        org.mockito.Mockito.clearInvocations(store);
        membershipRevoked = true;
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(403);
        assertThat(get("/api/mobile/v1/corporate/current", "client").statusCode()).isEqualTo(403);
        org.mockito.Mockito.verifyNoInteractions(store);
        membershipRevoked = false;
        for (String mismatch : List.of("user", "profile", "company")) {
            mismatchedMembership = mismatch;
            assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(403);
        }
        mismatchedMembership = null; membershipUnavailable = true;
        assertThat(get("/api/web/v1/corporate/current", "client").statusCode()).isEqualTo(503);
    }
    @Test void bankEndpointsRequireAdminInAdditionToResourcePermissions() throws Exception {
        // STAFF has resource permissions in the fixture, but lacks administrator entitlement.
        assertThat(get(bankPath(), "staff").statusCode()).isEqualTo(403);
        assertThat(get("/api/bank/v1/corporate/clients", "staff").statusCode()).isEqualTo(403);
        assertThat(request("PUT", bankPath()+"/state", "staff", "{\"expectedRevision\":1,\"state\":\"ACTIVE\"}", "not-admin").statusCode()).isEqualTo(403);
        assertThat(get(bankPath(), "bank").statusCode()).isEqualTo(200);
        adminRevoked = true;
        assertThat(get(bankPath(), "bank").statusCode()).isEqualTo(403);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
    }
    @Test void delegatedGrpcRequiresUserTokenAndCannotFallBackToSystemReads() throws Exception {
        io.grpc.ManagedChannel channel = io.grpc.netty.NettyChannelBuilder.forAddress("localhost", grpcServer.getPort())
                .sslContext(GrpcSslContexts.forClient().trustManager(pki.authority.toFile())
                        .keyManager(pki.reader.certificate().toFile(), pki.reader.privateKey().toFile()).build()).build();
        try {
            CorporateClientServiceGrpc.CorporateClientServiceBlockingStub client = CorporateClientServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5, java.util.concurrent.TimeUnit.SECONDS);
            ReadClientForUserRequest request = ReadClientForUserRequest.newBuilder().setClientId(company).setAccessToken("client").build();
            assertThat(client.readClientForUser(request).getClientId()).isEqualTo(company);
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.readClientForUser(request.toBuilder().setClientId(foreign).build()));
            grpcDenied(Status.Code.UNAUTHENTICATED, () -> client.readClientForUser(request.toBuilder().clearAccessToken().build()));
            grpcDenied(Status.Code.UNAUTHENTICATED, () -> client.readClientForUser(request.toBuilder().setAccessToken("bank").build()));
            membershipRevoked = true;
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.readClientForUser(request));
            membershipRevoked = false; deny = true;
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.readClientForUser(request));
            deny = false; membershipUnavailable = true;
            grpcDenied(Status.Code.UNAVAILABLE, () -> client.readClientForUser(request));
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.readClient(ReadClientRequest.newBuilder().setClientId(company).build()));
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.browseClients(BrowseClientsRequest.getDefaultInstance()));
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.locateBankClient(LocateBankClientRequest.getDefaultInstance()));
            grpcDenied(Status.Code.PERMISSION_DENIED, () -> client.changeClientState(ChangeClientStateRequest.getDefaultInstance()));
        } finally { channel.shutdownNow().awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS); }
    }
    @Test void managerReplacesAndRemovesLogoThatClientChannelsDisplay() throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PNG));
        assertThat(image("/api/web/v1/corporate/current/logo", "client").statusCode()).isEqualTo(404);
        HttpResponse<String> uploaded = upload(bankPath() + "/logo?expectedRevision=1", "bank", "image/png", PNG, "logo");
        assertThat(uploaded.statusCode()).isEqualTo(200);
        JsonNode card = json.readTree(uploaded.body());
        assertThat(card.get("revision").asLong()).isEqualTo(2);
        assertThat(card.get("logo").get("mediaType").asText()).isEqualTo("image/png");
        assertThat(card.get("logo").get("size").asInt()).isEqualTo(PNG.length);
        assertThat(card.get("logo").get("digest").asText()).isEqualTo(digest);
        HttpResponse<String> replay = upload(bankPath() + "/logo?expectedRevision=1", "bank", "image/png", PNG, "logo");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(json.readTree(replay.body()).get("revision").asLong()).isEqualTo(2);
        assertThat(upload(bankPath() + "/logo?expectedRevision=1", "bank", "image/png", PNG, "stale-logo").statusCode()).isEqualTo(409);
        for (String channel : List.of("web", "mobile")) {
            HttpResponse<byte[]> logo = image("/api/" + channel + "/v1/corporate/current/logo", "client");
            assertThat(logo.statusCode()).isEqualTo(200);
            assertThat(logo.body()).isEqualTo(PNG);
            assertThat(logo.headers().firstValue("Content-Type")).hasValue("image/png");
            assertThat(logo.headers().firstValue("ETag")).hasValue("\"" + digest + "\"");
            assertThat(logo.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
            assertThat(logo.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
            assertThat(get("/api/" + channel + "/v1/corporate/current/summary", "client").body()).contains(digest).doesNotContain(company);
        }
        assertThat(image(bankPath() + "/logo", "bank").body()).isEqualTo(PNG);
        HttpResponse<String> removed = request("DELETE", bankPath() + "/logo?expectedRevision=2", "bank", null, "remove-logo");
        assertThat(removed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(removed.body()).get("logo").isNull()).isTrue();
        assertThat(json.readTree(removed.body()).get("revision").asLong()).isEqualTo(3);
        assertThat(image("/api/mobile/v1/corporate/current/logo", "client").statusCode()).isEqualTo(404);
        assertThat(sql.scalar("SELECT count(*) FROM corporate.client_logos", Long.class)).isZero();
        assertThat(audited("CLIENT_LOGO_REPLACED", "SUCCESS")).isEqualTo(1);
        assertThat(audited("CLIENT_LOGO_REMOVED", "SUCCESS")).isEqualTo(1);
        assertThat(sql.scalar("SELECT caller FROM corporate.registry_audit WHERE action='REPLACE_LOGO'", String.class)).isEqualTo("http:bank:" + BANK);
    }
    @Test void invalidLogoUploadsAreRejectedAndAuditedWithoutChangingTheCard() throws Exception {
        String path = bankPath() + "/logo?expectedRevision=1";
        assertThat(upload(path, "bank", "image/jpeg", PNG, "mismatch").statusCode()).isEqualTo(400);
        assertThat(upload(path, "bank", "image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8), "svg").statusCode()).isEqualTo(400);
        assertThat(upload(path, "bank", "image/png", Arrays.copyOf(PNG, 512 * 1024 + 1), "large").statusCode()).isEqualTo(400);
        assertThat(upload(path, "bank", "text/plain", PNG, "text").statusCode()).isEqualTo(415);
        assertThat(upload(bankPath() + "/logo", "bank", "image/png", PNG, "no-revision").statusCode()).isEqualTo(400);
        assertThat(upload(path, "bank", "image/png", PNG, null).statusCode()).isEqualTo(400);
        assertThat(upload(path, null, "image/png", PNG, "anonymous").statusCode()).isEqualTo(401);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
        assertThat(queries.read(UUID.fromString(company)).logo()).isNull();
        assertThat(audited("CLIENT_LOGO_REPLACED", "DENIED")).isEqualTo(7);
        assertThat(audited("CLIENT_LOGO_REPLACED", "SUCCESS")).isZero();
    }
    @Test void logoChangesRequireUpdatePermissionAdministratorAndOpenCard() throws Exception {
        String path = bankPath() + "/logo?expectedRevision=1";
        assertThat(image(bankPath() + "/logo", "limited").statusCode()).isEqualTo(404);
        assertThat(upload(path, "limited", "image/png", PNG, "limited").statusCode()).isEqualTo(403);
        assertThat(request("DELETE", path, "limited", null, "limited-remove").statusCode()).isEqualTo(403);
        assertThat(upload(path, "staff", "image/png", PNG, "staff").statusCode()).isEqualTo(403);
        assertThat(upload(path, "client", "image/png", PNG, "client").statusCode()).isEqualTo(401);
        membershipRevoked = true;
        assertThat(image("/api/web/v1/corporate/current/logo", "client").statusCode()).isEqualTo(403);
        membershipRevoked = false;
        assertThat(request("PUT", bankPath()+"/state", "bank", "{\"expectedRevision\":1,\"state\":\"CLOSED\"}", "close").statusCode()).isEqualTo(200);
        assertThat(upload(bankPath() + "/logo?expectedRevision=2", "bank", "image/png", PNG, "closed").statusCode()).isEqualTo(409);
        assertThat(request("DELETE", bankPath() + "/logo?expectedRevision=2", "bank", null, "closed-remove").statusCode()).isEqualTo(409);
        assertThat(queries.read(UUID.fromString(company)).logo()).isNull();
    }
    @Test void stateNamesAreValidatedOutsideTheController() throws Exception {
        assertThat(request("PUT", bankPath()+"/state", "bank", "{\"expectedRevision\":1,\"state\":\"REOPENED\"}", "unknown").statusCode()).isEqualTo(400);
        assertThat(get("/api/bank/v1/corporate/clients?state=REOPENED", "bank").statusCode()).isEqualTo(400);
        assertThat(get("/api/bank/v1/corporate/clients?kind=LIMITED_LIABILITY&state=PENDING", "bank").statusCode()).isEqualTo(200);
        assertThat(audited("CLIENT_STATE_CHANGED", "DENIED")).isEqualTo(1);
    }
    void grant(String... permissions) {
        Set<String> grants = new HashSet<>(Set.of("CORPORATE_DETAILS_READ/READ"));
        for (String permission : permissions) grants.add("CORPORATE_" + permission + "_UPDATE/UPDATE");
        clientGrants = Set.copyOf(grants);
    }
    String presentation(long revision, String phone, String website, String description) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("expectedRevision", revision); body.put("phone", phone); body.put("website", website); body.put("description", description);
        return json.writeValueAsString(body);
    }
    @Test void companyUserSeesFreshPermissionTableOfTheCorporateCatalogue() throws Exception {
        grant("WEBSITE");
        for (String channel : List.of("web", "mobile")) {
            HttpResponse<String> response = get("/api/" + channel + "/v1/corporate/current/permissions", "client");
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode table = json.readTree(response.body());
            assertThat(table.get("catalogueVersion").asInt()).isEqualTo(1);
            List<String> granted = new ArrayList<>(), codes = new ArrayList<>();
            for (JsonNode row : table.get("permissions")) {
                codes.add(row.get("featureCode").asText() + "/" + row.get("action").asText());
                assertThat(row.get("title").asText()).isNotBlank();
                if (row.get("granted").asBoolean()) granted.add(row.get("featureCode").asText());
            }
            assertThat(codes).containsExactly("CORPORATE_DETAILS_READ/READ", "CORPORATE_LOGO_UPDATE/UPDATE", "CORPORATE_PHONE_UPDATE/UPDATE",
                    "CORPORATE_WEBSITE_UPDATE/UPDATE", "CORPORATE_DESCRIPTION_UPDATE/UPDATE");
            assertThat(granted).containsExactly("CORPORATE_DETAILS_READ", "CORPORATE_WEBSITE_UPDATE");
        }
        grant("WEBSITE", "LOGO");
        assertThat(get("/api/web/v1/corporate/current/permissions", "client").body()).contains("\"featureCode\":\"CORPORATE_LOGO_UPDATE\"");
        membershipRevoked = true;
        assertThat(get("/api/web/v1/corporate/current/permissions", "client").statusCode()).isEqualTo(403);
        membershipRevoked = false; policyUnavailable = true;
        assertThat(get("/api/web/v1/corporate/current/permissions", "client").statusCode()).isEqualTo(503);
        assertThat(get("/api/web/v1/corporate/current/permissions", "bank").statusCode()).isEqualTo(401);
    }
    @Test void companyUserChangesOnlyThePresentationFieldsTheyAreAllowedTo() throws Exception {
        grant("WEBSITE");
        String path = "/api/web/v1/corporate/current/presentation";
        JsonNode initial = json.readTree(get(path, "client").body());
        assertThat(initial.get("revision").asLong()).isEqualTo(1);
        assertThat(initial.get("phone").isNull()).isTrue();
        HttpResponse<String> site = request("PUT", path, "client", presentation(1, null, " https://example.test ", ""), "site");
        assertThat(site.statusCode()).isEqualTo(200);
        assertThat(json.readTree(site.body()).get("website").asText()).isEqualTo("https://example.test");
        assertThat(json.readTree(site.body()).get("revision").asLong()).isEqualTo(2);
        assertThat(json.readTree(request("PUT", path, "client", presentation(1, null, " https://example.test ", ""), "site").body())
                .get("revision").asLong()).isEqualTo(2);
        String withPhone = presentation(2, "+380441234567", "https://example.test", null);
        assertThat(request("PUT", path, "client", withPhone, "phone").statusCode()).isEqualTo(403);
        assertThat(request("PUT", path, "client", presentation(2, null, "https://example.test", "Виробник меблів"), "about").statusCode()).isEqualTo(403);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(2);
        grant("WEBSITE", "PHONE");
        assertThat(json.readTree(request("PUT", "/api/mobile/v1/corporate/current/presentation", "client", withPhone, "phone").body())
                .get("revision").asLong()).isEqualTo(3);
        HttpResponse<String> unchanged = request("PUT", path, "client", withPhone.replace("\"expectedRevision\":2", "\"expectedRevision\":3"), "same");
        assertThat(json.readTree(unchanged.body()).get("revision").asLong()).isEqualTo(3);
        Client stored = queries.read(UUID.fromString(company));
        assertThat(stored.details().phone()).isEqualTo("+380441234567");
        assertThat(stored.presentation().website()).isEqualTo("https://example.test");
        assertThat(stored.details().email()).isEqualTo("office@example.test");
        assertThat(get("/api/web/v1/corporate/current/contacts", "client").body()).contains("https://example.test", "+380441234567");
        JsonNode bank = json.readTree(get(bankPath(), "bank").body());
        assertThat(bank.get("presentation").get("website").asText()).isEqualTo("https://example.test");
        assertThat(bank.get("details").get("phone").asText()).isEqualTo("+380441234567");
        assertThat(audited("CLIENT_PRESENTATION_REPLACED", "SUCCESS")).isEqualTo(2);
        assertThat(audited("CLIENT_PRESENTATION_REPLACED", "DENIED")).isEqualTo(2);
        String payload = sql.scalar("SELECT payload FROM corporate.audit_outbox WHERE payload::jsonb->>'action'='CLIENT_PRESENTATION_REPLACED' "
                + "AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_SUCCESS' LIMIT 1", String.class);
        assertThat(payload).contains("AUDIT_ACTOR_TYPE_CUSTOMER_USER", CLIENT, PROFILE, company);
        assertThat(sql.list("SELECT DISTINCT caller FROM corporate.registry_audit WHERE action='REPLACE_PRESENTATION'", String.class))
                .containsExactly("http:client:" + CLIENT);
    }
    @Test void companyLogoNeedsItsOwnPermission() throws Exception {
        String path = "/api/web/v1/corporate/current/logo";
        assertThat(upload(path + "?expectedRevision=1", "client", "image/png", PNG, "logo").statusCode()).isEqualTo(403);
        grant("LOGO");
        HttpResponse<String> uploaded = upload(path + "?expectedRevision=1", "client", "image/png", PNG, "logo");
        assertThat(uploaded.statusCode()).isEqualTo(200);
        assertThat(json.readTree(uploaded.body()).get("logo").get("mediaType").asText()).isEqualTo("image/png");
        assertThat(image(path, "client").body()).isEqualTo(PNG);
        assertThat(image(bankPath() + "/logo", "bank").body()).isEqualTo(PNG);
        HttpResponse<String> removed = request("DELETE", "/api/mobile/v1/corporate/current/logo?expectedRevision=2", "client", null, "remove");
        assertThat(removed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(removed.body()).get("revision").asLong()).isEqualTo(3);
        assertThat(sql.list("SELECT DISTINCT caller FROM corporate.registry_audit WHERE action IN ('REPLACE_LOGO','REMOVE_LOGO')", String.class))
                .containsExactly("http:client:" + CLIENT);
    }
    @Test void invalidOrAnonymousPresentationChangesAreRefusedAndAudited() throws Exception {
        grant("LOGO", "PHONE", "WEBSITE", "DESCRIPTION");
        String path = "/api/web/v1/corporate/current/presentation";
        assertThat(request("PUT", path, "client", presentation(1, null, "javascript:alert(1)", null), "script").statusCode()).isEqualTo(400);
        assertThat(request("PUT", path, "client", presentation(1, null, "ftp://example.test", null), "ftp").statusCode()).isEqualTo(400);
        assertThat(request("PUT", path, "client", presentation(1, null, null, "д".repeat(2001)), "long").statusCode()).isEqualTo(400);
        assertThat(request("PUT", path, "client", presentation(1, null, "https://example.test", null), null).statusCode()).isEqualTo(400);
        assertThat(request("PUT", path, null, presentation(1, null, "https://example.test", null), "anonymous").statusCode()).isEqualTo(401);
        assertThat(request("PUT", "/api/mobile/v1/corporate/current/presentation", null, presentation(1, null, null, null), "mobile").statusCode()).isEqualTo(401);
        assertThat(request("PUT", path, "bank", presentation(1, null, "https://example.test", null), "bank").statusCode()).isEqualTo(401);
        mismatchedMembership = "company";
        assertThat(request("PUT", path, "client", presentation(1, null, "https://example.test", null), "foreign").statusCode()).isEqualTo(403);
        assertThat(queries.read(UUID.fromString(company)).revision()).isEqualTo(1);
        assertThat(audited("CLIENT_PRESENTATION_REPLACED", "DENIED")).isEqualTo(8);
        List<String> anonymous = sql.list("SELECT payload FROM corporate.audit_outbox WHERE payload::jsonb->'actor'->>'type'='AUDIT_ACTOR_TYPE_ANONYMOUS'", String.class);
        assertThat(anonymous).hasSize(3).anySatisfy(p -> assertThat(p).contains("AUDIT_CHANNEL_MOBILE")).anySatisfy(p -> assertThat(p).contains("AUDIT_CHANNEL_WEB"));
    }
    @Test void bankDetailsReplacementKeepsTheCompanyPresentation() throws Exception {
        grant("WEBSITE", "DESCRIPTION");
        assertThat(request("PUT", "/api/web/v1/corporate/current/presentation", "client",
                presentation(1, null, "https://example.test", "Виробник меблів"), "about").statusCode()).isEqualTo(200);
        String details = "{\"expectedRevision\":2,\"details\":{\"legalName\":\"Банківська назва\",\"resident\":true,\"additionalActivities\":[]}}";
        assertThat(request("PUT", bankPath() + "/details", "bank", details, "bank-details").statusCode()).isEqualTo(200);
        Client stored = queries.read(UUID.fromString(company));
        assertThat(stored.details().legalName()).isEqualTo("Банківська назва");
        assertThat(stored.presentation()).isEqualTo(new ua.obs.corporate.domain.model.ClientPresentation("https://example.test", "Виробник меблів"));
        assertThat(get("/api/mobile/v1/corporate/current/summary", "client").body()).contains("Виробник меблів");
    }
    private void grpcDenied(Status.Code expected, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(io.grpc.StatusRuntimeException.class,
                ex -> assertThat(ex.getStatus().getCode()).isEqualTo(expected));
    }

}
