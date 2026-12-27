package ua.obs.corporate.domain.repository;

import java.util.UUID;

import ua.obs.corporate.domain.model.ClientLogoImage;

/**
 * Writes image bytes in the caller's active write transaction without committing it. Aggregate metadata and bytes are
 * updated in that same transaction so they roll back together; these operations never change the aggregate's revision.
 */
public interface ClientLogoWriter {
    /**
     * Stores or replaces bytes for an existing client, whose logo metadata the caller has already updated. Flushes the
     * bytes so constraint or optimistic revision failures surface as a RegistryProblem before the call returns.
     */
    void storeLogo(UUID id, ClientLogoImage image);

    /** Deletes and flushes the stored bytes after the caller clears the aggregate metadata; absent bytes are a no-op. */
    void deleteLogo(UUID id);
}
