package ua.obs.corporate.infrastructure.security;

import java.util.HashSet;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class CorporateKeys {
    final AeadKeyRing cursors;
    final AeadKeyRing references;
    final AeadKeyRing receipts;

    public CorporateKeys(CorporateCryptoProperties properties,
                         @Value("${corporate.cursor-key:}") String cursor,
                         @Value("${corporate.http.reference-key:}") String reference,
                         @Value("${corporate.receipt-key:}") String receipt) {
        Set<String> distinct = new HashSet<>();
        cursors = new AeadKeyRing(properties.cursors(), cursor, distinct);
        references = reference.isEmpty() && properties.references() == null
                ? null : new AeadKeyRing(properties.references(), reference, distinct);
        receipts = new AeadKeyRing(properties.receipts(), receipt, distinct);
    }
}
