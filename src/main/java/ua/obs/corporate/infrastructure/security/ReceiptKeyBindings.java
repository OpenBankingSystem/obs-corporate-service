package ua.obs.corporate.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.TreeSet;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Prevent a misconfigured replica from writing unreadable snapshots under an existing ID. */
@Component
@DependsOnDatabaseInitialization
public final class ReceiptKeyBindings implements SmartInitializingSingleton {
    private final AeadKeyRing keys;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public ReceiptKeyBindings(CorporateKeys keys, JdbcClient jdbc, PlatformTransactionManager manager) {
        this.keys = keys.receipts;
        this.jdbc = jdbc;
        transactions = new TransactionTemplate(manager);
    }

    @Override
    public void afterSingletonsInstantiated() {
        transactions.executeWithoutResult(status -> {
            // Acquire conflicting unique-key locks in the same order on every replica.
            for (String id : new TreeSet<>(keys.ids())) register(id);
            if (!keys.ids().containsAll(jdbc.sql("""
                    SELECT DISTINCT response_key_id FROM corporate.mutation_receipts WHERE response_version = 2
                    """).query(String.class).list()))
                throw new IllegalStateException("Missing key for retained mutation receipts");
        });
    }

    private void register(String id) {
        String algorithm = keys.algorithm(id);
        byte[] context = ("obs-corporate:receipt-key-check:v1:" + algorithm + ":" + id).getBytes(StandardCharsets.UTF_8);
        try {
            int inserted = jdbc.sql("""
                    INSERT INTO corporate.receipt_key_bindings (key_id, algorithm, key_check)
                    VALUES (?, ?, ?) ON CONFLICT (key_id) DO NOTHING
                    """).params(id, algorithm, keys.seal(id, new byte[0], context)).update();
            if (inserted == 0) {
                byte[] check = jdbc.sql("""
                        SELECT key_check FROM corporate.receipt_key_bindings WHERE key_id = ? AND algorithm = ?
                        """).params(id, algorithm).query(byte[].class).optional()
                        .orElseThrow(() -> new IllegalStateException("Receipt key ID already bound to another algorithm"));
                keys.open(id, algorithm, check, context);
            }
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Receipt key does not match its registered ID", ex);
        }
    }
}
