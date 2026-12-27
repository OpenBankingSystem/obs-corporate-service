package ua.obs.corporate.application.idempotency;

import java.util.UUID;

/**
 * Fingerprint input of the onboarding activation step. Earlier releases recorded these exact bytes in receipts, so they
 * must stay byte-identical: otherwise a command retried across a deployment fails with IDEMPOTENCY_CONFLICT.
 */
@FunctionalInterface
public interface ActivationFingerprints {
    byte[] of(UUID clientId, long expectedRevision, String key);
}
