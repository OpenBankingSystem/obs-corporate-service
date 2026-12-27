package ua.obs.corporate.application.idempotency;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.BusinessIdentifierScheme;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientIdentifier;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientPresentation;
import ua.obs.corporate.domain.model.ClientState;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The mutation workflow also works with replacement receipt and snapshot adapters. */
class IdempotentClientMutationsTest {
    private static final String CALLER = "spiffe://obs.test/writer";
    private static final Instant AT = Instant.parse("2026-01-02T03:04:05Z");
    private final MemoryReceipts receipts = new MemoryReceipts();
    private final ClientMutations mutations = new IdempotentClientMutations(receipts, new MemorySnapshots(),
            Clock.fixed(AT, ZoneOffset.UTC));

    @Test
    void retriesReturnTheOriginalSnapshotWithoutExecutingTheMutationAgain() {
        Client original = card(ClientState.PENDING, 1);
        AtomicInteger executions = new AtomicInteger();
        byte[] payload = {1, 2, 3};

        Client result = mutations.execute(CALLER, ClientChange.REGISTER, "request", payload, () -> {
            executions.incrementAndGet();
            return original;
        });
        Client replay = mutations.execute(CALLER, ClientChange.REGISTER, "request", payload.clone(), () -> {
            executions.incrementAndGet();
            return card(ClientState.ACTIVE, 2);
        });

        assertThat(result).isEqualTo(original);
        assertThat(replay).isEqualTo(original);
        assertThat(executions).hasValue(1);
        assertThat(receipts.size()).isEqualTo(1);
        assertThat(receipts.lockCount(CALLER, ClientChange.REGISTER, "request")).isEqualTo(2);
    }

    @Test
    void aChangedPayloadConflictsWithoutRunningOrOverwritingTheOriginalMutation() {
        Client original = card(ClientState.PENDING, 1);
        mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> original);

        assertThatThrownBy(() -> mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{2}, () -> {
            throw new AssertionError("Conflicting request must not execute");
        })).isInstanceOfSatisfying(RegistryProblem.class,
                problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.IDEMPOTENCY_CONFLICT));

        assertThat(mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> {
            throw new AssertionError("Original request must replay");
        })).isEqualTo(original);
        assertThat(receipts.size()).isEqualTo(1);
        assertThat(receipts.lockCount(CALLER, ClientChange.REGISTER, "request")).isEqualTo(3);
    }

    @Test
    void callerOperationAndKeyGiveRequestsSeparateNamespaces() {
        Client pending = card(ClientState.PENDING, 1);
        Client active = card(ClientState.ACTIVE, 2);
        Client suspended = card(ClientState.SUSPENDED, 3);
        Client closed = card(ClientState.CLOSED, 4);

        assertThat(mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> pending)).isEqualTo(pending);
        assertThat(mutations.execute("spiffe://obs.test/other", ClientChange.REGISTER, "request", new byte[]{2}, () -> active))
                .isEqualTo(active);
        assertThat(mutations.execute(CALLER, ClientChange.CHANGE_STATE, "request", new byte[]{3}, () -> suspended)).isEqualTo(suspended);
        assertThat(mutations.execute(CALLER, ClientChange.REGISTER, "other-key", new byte[]{4}, () -> closed)).isEqualTo(closed);

        assertThat(receipts.size()).isEqualTo(4);
        assertThat(mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> {
            throw new AssertionError("Other namespaces must leave the original receipt intact");
        })).isEqualTo(pending);
    }

    @Test
    void aFailedMutationLeavesNoReceiptAndCanBeRetried() {
        RuntimeException failure = new IllegalStateException("mutation failed");

        assertThatThrownBy(() -> mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> {
            throw failure;
        })).isSameAs(failure);
        assertThat(receipts.size()).isZero();

        Client recovered = card(ClientState.PENDING, 1);
        assertThat(mutations.execute(CALLER, ClientChange.REGISTER, "request", new byte[]{1}, () -> recovered)).isEqualTo(recovered);
        assertThat(receipts.size()).isEqualTo(1);
        assertThat(receipts.lockCount(CALLER, ClientChange.REGISTER, "request")).isEqualTo(2);
    }

    private static Client card(ClientState state, long revision) {
        ClientDetails details = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ Приклад", null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001"), new ClientBankReference("bank", "1"),
                true, null, null, null, null, null, null, null, null, List.of());
        return new Client(UUID.fromString("019d0100-0000-7000-8000-000000000001"), details, state, revision, AT, AT,
                state == ClientState.CLOSED ? AT : null, null, ClientPresentation.NONE);
    }

    private record Request(String caller, String operation, String key) { }

    /** Enforces the port's lock-before-read/write contract and retains immutable receipt snapshots. */
    private static class MemoryReceipts implements MutationReceipts {
        private final Map<Request, RecordedMutation> completed = new HashMap<>();
        private final List<Request> locks = new ArrayList<>();
        private Request locked;

        @Override
        public void lock(String caller, String operation, String key) {
            locked = new Request(caller, operation, key);
            locks.add(locked);
        }

        @Override
        public Optional<RecordedMutation> find(String caller, String operation, String key) {
            Request request = new Request(caller, operation, key);
            requireLock(request);
            return Optional.ofNullable(completed.get(request));
        }

        @Override
        public void record(String caller, String operation, String key, byte[] fingerprint, byte[] response, Instant at) {
            Request request = new Request(caller, operation, key);
            requireLock(request);
            if (completed.putIfAbsent(request, new RecordedMutation(fingerprint, response)) != null)
                throw new IllegalStateException("Cannot overwrite a completed request");
        }

        public int size() {
            return completed.size();
        }

        public long lockCount(String caller, ClientChange change, String key) {
            Request request = new Request(caller, change.name(), key);
            return locks.stream().filter(request::equals).count();
        }

        private void requireLock(Request request) {
            if (!request.equals(locked)) throw new IllegalStateException("Receipt access requires its request lock");
        }
    }

    /** Lossless snapshot tokens for this adapter, independent of the production protobuf encoding. */
    private static class MemorySnapshots implements ClientSnapshotCodec {
        private final Map<Integer, Client> snapshots = new HashMap<>();

        @Override
        public byte[] encode(Client client) {
            int id = snapshots.size() + 1;
            snapshots.put(id, client);
            return ByteBuffer.allocate(Integer.BYTES).putInt(id).array();
        }

        @Override
        public Client decode(byte[] response) {
            Client snapshot = snapshots.get(ByteBuffer.wrap(response).getInt());
            if (snapshot == null) throw new IllegalStateException("Unknown snapshot");
            return snapshot;
        }
    }
}
