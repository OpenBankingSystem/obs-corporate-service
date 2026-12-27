package ua.obs.corporate.infrastructure.security;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.reference.ClientReferences;
import ua.obs.corporate.application.exception.RequestFailure;

/** Opaque external reference. Authorisation still requires a live permission check. */
@Component
public final class EncryptedClientReferences implements ClientReferences {
    private final AeadKeyRing keys;

    public EncryptedClientReferences(CorporateKeys keys) {
        this.keys = keys.references;
    }

    @Override
    public String encode(UUID id) {
        configured();
        try {
            byte[] payload = ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                    .putLong(id.getLeastSignificantBits()).array();
            return keys.token("c2", "", payload);
        } catch (GeneralSecurityException ex) {
            throw RequestFailure.unavailable("REFERENCE_SERVICE_UNAVAILABLE");
        }
    }

    @Override
    public UUID decode(String value) {
        configured();
        try {
            if (value == null) throw new IllegalArgumentException();
            byte[] bytes = value.length() == 62 && value.startsWith("c1_")
                    ? keys.readLegacy(value.substring(3), "obs-corporate:client-ref:v1", 16)
                    : keys.readToken(value, "c2", "", 16);
            ByteBuffer result = ByteBuffer.wrap(bytes);
            UUID id = new UUID(result.getLong(), result.getLong());
            if (id.version() != 7 || id.variant() != 2) throw new IllegalArgumentException();
            return id;
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw RequestFailure.invalid("INVALID_CLIENT_REFERENCE");
        }
    }

    private void configured() {
        if (keys == null) throw RequestFailure.unavailable("REFERENCE_SERVICE_UNAVAILABLE");
    }
}
