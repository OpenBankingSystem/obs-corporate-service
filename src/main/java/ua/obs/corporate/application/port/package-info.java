/**
 * Inbound application contracts. Registry callers supply verified identity, validated domain values and stable
 * idempotency payloads; channel use cases perform their own live membership and permission checks.
 * Each registry mutation is atomic with its receipt and journal, checks the expected revision before changing an
 * existing aggregate, and returns the persisted snapshot including the store-assigned revision. Replays return the
 * original snapshot. State/presentation/logo-removal no-ops do not advance the revision or create a change event.
 * Reads report absent clients or logos as NOT_FOUND. Onboarding intentionally commits registration and activation
 * separately so a retry can recover after either step.
 */
package ua.obs.corporate.application.port;
