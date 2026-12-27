package ua.obs.corporate.application.idempotency;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.Client;

/** Receipt locking, payload matching and snapshot replay, independent of the business mutation. */
@Component
public class IdempotentClientMutations implements ClientMutations {
    private final MutationReceipts receipts;
    private final ClientSnapshotCodec responses;
    private final Clock clock;

    public IdempotentClientMutations(MutationReceipts receipts, ClientSnapshotCodec responses, Clock clock) {
        this.receipts = receipts;
        this.responses = responses;
        this.clock = clock;
    }

    @Override
    public Client execute(String caller, ClientChange change, String key, byte[] payload, Supplier<Client> action) {
        byte[] fingerprint = digest(payload);
        receipts.lock(caller, change.name(), key);
        Optional<RecordedMutation> replay = receipts.find(caller, change.name(), key);
        if (replay.isPresent()) {
            if (!MessageDigest.isEqual(fingerprint, replay.get().fingerprint()))
                throw new RegistryProblem(RegistryProblem.Reason.IDEMPOTENCY_CONFLICT);
            return responses.decode(replay.get().response());
        }
        Client result = action.get();
        receipts.record(caller, change.name(), key, fingerprint, responses.encode(result), clock.instant().truncatedTo(ChronoUnit.MICROS));
        return result;
    }

    private static byte[] digest(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot process mutation receipt", failure);
        }
    }
}
