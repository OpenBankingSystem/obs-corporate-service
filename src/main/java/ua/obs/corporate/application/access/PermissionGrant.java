package ua.obs.corporate.application.access;

/** One row of a user's permission table: a fresh decision, never cached. */
public record PermissionGrant(ClientPermission permission, boolean granted) { }
