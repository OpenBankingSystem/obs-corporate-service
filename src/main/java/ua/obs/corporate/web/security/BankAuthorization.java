package ua.obs.corporate.web.security;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.BankPermission;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.access.PermissionAccess;

@Component("bankAuthorization")
public final class BankAuthorization {
    private final PermissionAccess access;

    public BankAuthorization(PermissionAccess access) {
        this.access = access;
    }

    public boolean isAdmin(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AccessIdentity identity)
                || identity.realm() != Realm.BANK) return false;
        // The bank policy service is authoritative for the administrator entitlement.
        // A client role, request header or user-supplied principal attribute cannot grant it.
        access.require(identity, null, BankPermission.ADMIN);
        return true;
    }
}
