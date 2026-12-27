package ua.obs.corporate.infrastructure.persistence;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ua.obs.corporate.infrastructure.persistence.entity.MutationReceiptEntity;
import ua.obs.corporate.infrastructure.persistence.repository.MutationReceiptJpaRepository;
import ua.obs.corporate.infrastructure.security.ReceiptCipher;

/** Explicit maintenance mode. Each batch commits separately and can be resumed after a restart. */
@Component
@ConditionalOnProperty(name = "corporate.crypto.rekey-receipts", havingValue = "true")
public final class ReceiptRekey implements ApplicationRunner {
    private final MutationReceiptJpaRepository repository;
    private final ReceiptCipher cipher;
    private final TransactionTemplate transactions;

    public ReceiptRekey(MutationReceiptJpaRepository repository, ReceiptCipher cipher, PlatformTransactionManager manager) {
        this.repository = repository;
        this.cipher = cipher;
        transactions = new TransactionTemplate(manager);
    }

    @Override
    public void run(ApplicationArguments arguments) {
        while (Boolean.TRUE.equals(transactions.execute(status -> rekeyBatch()))) {
            // Release row locks and persistence context before claiming the next batch.
        }
    }

    private boolean rekeyBatch() {
        List<MutationReceiptEntity> batch = repository.forRekey(cipher.activeId(), cipher.algorithm());
        for (MutationReceiptEntity row : batch) {
            ReceiptCipher.Identity identity = row.identity();
            row.replace(cipher.seal(identity, cipher.open(identity, row.snapshot())));
        }
        return !batch.isEmpty();
    }
}
