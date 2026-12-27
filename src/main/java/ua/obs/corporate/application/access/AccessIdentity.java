package ua.obs.corporate.application.access;

import java.util.UUID;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;

public record AccessIdentity(Realm realm, UUID userId, UUID sessionId, UUID profileId, UUID clientId) {
        public String auditCaller() {
            return "http:" + realm.name().toLowerCase(java.util.Locale.ROOT) + ":" + userId;
        }
    }
