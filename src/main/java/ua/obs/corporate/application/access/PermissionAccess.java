package ua.obs.corporate.application.access;

import java.util.UUID;

/** Authorizes client actions and registry-wide actions independently of token resolution. */
public interface PermissionAccess {
    /** Refuses with DENIED unless granted for the client, or for the whole registry when clientId is null. */
    void require(AccessIdentity identity, UUID clientId, Permission permission);

    /** The same fresh decision as {@link #require} without refusing; an unavailable dependency still fails closed. */
    boolean allows(AccessIdentity identity, UUID clientId, Permission permission);
}
