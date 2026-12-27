package ua.obs.corporate.application.access;

/** Resolves a bearer token into the identity required by the selected channel. */
public interface AccessAuthentication {
    enum Realm {CLIENT, BANK}

    AccessIdentity authenticate(Realm realm, String token);
}
