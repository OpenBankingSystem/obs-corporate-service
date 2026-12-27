package ua.obs.corporate.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

import org.springframework.stereotype.Component;

/** Authenticates the entire receipt identity, request fingerprint and envelope metadata. */
@Component
public final class ReceiptCipher {
    private final AeadKeyRing keys;

    public ReceiptCipher(CorporateKeys keys) {
        this.keys = keys.receipts;
    }

    public record Identity(String caller, String operation, String request, byte[] fingerprint) {
        private byte[] context(String algorithm, String keyId) {
            // PostgreSQL text never contains NUL.
            return String.join("\0", "obs-corporate:receipt:v2", algorithm, keyId, caller, operation,
                    request, HexFormat.of().formatHex(fingerprint)).getBytes(StandardCharsets.UTF_8);
        }
    }

    public record Snapshot(short version, String algorithm, String keyId, byte[] response) { }

    public String activeId() { return keys.activeId(); }
    public String algorithm() { return keys.algorithm(); }

    public Snapshot seal(Identity identity, byte[] response) {
        try {
            byte[] sealed = keys.seal(response, identity.context(algorithm(), activeId()));
            return new Snapshot((short) 2, algorithm(), activeId(), sealed);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot encrypt mutation receipt", ex);
        }
    }

    public byte[] open(Identity identity, Snapshot snapshot) {
        // PostgreSQL enforces v2 on all writes, including updates of old records.
        if (snapshot.version() == 1 && snapshot.keyId() == null && snapshot.algorithm() == null)
            return snapshot.response().clone();
        if (snapshot.version() != 2 || snapshot.keyId() == null || snapshot.algorithm() == null)
            throw new IllegalStateException("Unsupported mutation receipt");
        try {
            return keys.open(snapshot.keyId(), snapshot.algorithm(), snapshot.response(),
                    identity.context(snapshot.algorithm(), snapshot.keyId()));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot authenticate mutation receipt", ex);
        }
    }
}
