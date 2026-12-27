package ua.obs.corporate.application.reference;

import java.util.UUID;

/** Opaque client references; decoding invalid references fails with INVALID_CLIENT_REFERENCE. */
public interface ClientReferences {
    String encode(UUID id);
    UUID decode(String value);
}
