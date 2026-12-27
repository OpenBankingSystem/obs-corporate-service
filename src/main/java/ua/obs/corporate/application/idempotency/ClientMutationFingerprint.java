package ua.obs.corporate.application.idempotency;

import java.util.UUID;

/** Binds a REST mutation body to the decoded client, so one key cannot be replayed against another card. */
public record ClientMutationFingerprint(UUID clientId, Object body) { }
