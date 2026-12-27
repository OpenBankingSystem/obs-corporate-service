package ua.obs.corporate.infrastructure.security;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import ua.obs.corporate.application.pagination.PageCursors;
import ua.obs.corporate.application.pagination.PagePosition;
import ua.obs.corporate.domain.exception.RegistryProblem;

@Component
public class EncryptedPageCursors implements PageCursors {

    private final AeadKeyRing keys;
    private final Clock clock;

    public EncryptedPageCursors(CorporateKeys keys, Clock clock) {
        this.keys = keys.cursors;
        this.clock = clock;
    }

    @Override
    public String write(PagePosition position, String scope) {
        try {
            byte[] payload = ByteBuffer.allocate(36).putLong(clock.instant().getEpochSecond())
                    .putLong(position.createdAt().getEpochSecond()).putInt(position.createdAt().getNano())
                    .putLong(position.id().getMostSignificantBits()).putLong(position.id().getLeastSignificantBits()).array();
            return keys.token("p2", scope, payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot issue page cursor", ex);
        }
    }

    @Override
    public PagePosition read(String token, String scope) {
        try {
            // A legacy cursor is exactly 64 bytes encoded without padding, with no prefix.
            byte[] bytes = token.length() == 86 ? keys.readLegacy(token, scope, 36)
                    : keys.readToken(token, "p2", scope, 36);
            ByteBuffer payload = ByteBuffer.wrap(bytes);
            long issuedAt = payload.getLong(), now = clock.instant().getEpochSecond();
            if (issuedAt > now + 5 || now - issuedAt >= 900) throw new IllegalArgumentException();
            long seconds = payload.getLong();
            int nanos = payload.getInt();
            if (nanos < 0 || nanos > 999999999) throw new IllegalArgumentException();
            return new PagePosition(Instant.ofEpochSecond(seconds, nanos), new UUID(payload.getLong(), payload.getLong()));
        } catch (Exception ex) {
            throw new RegistryProblem(RegistryProblem.Reason.INVALID_REQUEST);
        }
    }
}
