package ua.obs.corporate.infrastructure.persistence;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Repository;
import ua.obs.corporate.application.idempotency.MutationReceipts;
import ua.obs.corporate.application.idempotency.RecordedMutation;
import ua.obs.corporate.infrastructure.persistence.entity.MutationKey;
import ua.obs.corporate.infrastructure.persistence.entity.MutationReceiptEntity;
import ua.obs.corporate.infrastructure.persistence.repository.MutationReceiptJpaRepository;
import ua.obs.corporate.infrastructure.security.ReceiptCipher;

@Repository
public class JpaMutationReceipts implements MutationReceipts {
    private final MutationReceiptJpaRepository receipts;
    private final ReceiptCipher cipher;

    public JpaMutationReceipts(MutationReceiptJpaRepository receipts, ReceiptCipher cipher) {
        this.cipher = cipher;
        this.receipts = receipts;
    }

    @Override
    public void lock(String caller, String operation, String key) {
        // The length prefix keeps caller boundaries unambiguous in the lock namespace.
        receipts.lockRequest(caller.length() + ":" + caller + ":" + operation + ":" + key);
    }

    @Override
    public Optional<RecordedMutation> find(String caller, String operation, String key) {
        return receipts.findById(new MutationKey(caller, operation, key))
                .map(receipt -> new RecordedMutation(receipt.getFingerprint(), cipher.open(receipt.identity(), receipt.snapshot())));
    }

    @Override
    public void record(String caller, String operation, String key, byte[] fingerprint, byte[] response, Instant at) {
        ReceiptCipher.Identity identity = new ReceiptCipher.Identity(caller, operation, key, fingerprint);
        ReceiptCipher.Snapshot sealed = cipher.seal(identity, response);
        PersistenceFailures.translate(() -> receipts.saveAndFlush(
                new MutationReceiptEntity(new MutationKey(caller, operation, key), fingerprint, sealed, at)));
    }
}
