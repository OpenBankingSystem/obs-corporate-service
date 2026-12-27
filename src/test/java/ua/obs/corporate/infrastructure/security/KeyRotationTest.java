package ua.obs.corporate.infrastructure.security;

import static org.assertj.core.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.application.pagination.PagePosition;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.infrastructure.security.CorporateCryptoProperties.Key;
import ua.obs.corporate.infrastructure.security.CorporateCryptoProperties.Ring;
import ua.obs.corporate.infrastructure.security.ReceiptCipher.Identity;
import ua.obs.corporate.infrastructure.security.ReceiptCipher.Snapshot;

class KeyRotationTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID CLIENT = UUID.fromString("01960000-0000-7000-8000-000000000001");
    private static final PagePosition POSITION = new PagePosition(NOW.minusSeconds(1), CLIENT);
    private static final String LONG_ID = "a12345678901234567890123";

    @Test
    void readsOriginalUnversionedCursorsAndC1ReferencesDuringMigration() throws Exception {
        String originalRef = "c1_" + legacy(secret(2), "obs-corporate:client-ref:v1", id(ByteBuffer.allocate(16)));
        String originalPage = legacy(secret(1), "scope", id(ByteBuffer.allocate(36)
                .putLong(NOW.getEpochSecond()).putLong(POSITION.createdAt().getEpochSecond()).putInt(0)));
        CorporateKeys overlap = keys(LONG_ID, true);
        assertThat(new EncryptedClientReferences(overlap).decode(originalRef)).isEqualTo(CLIENT);
        assertThat(new EncryptedPageCursors(overlap, CLOCK).read(originalPage, "scope")).isEqualTo(POSITION);
        CorporateKeys retired = keys(LONG_ID, false);
        assertThatThrownBy(() -> new EncryptedClientReferences(retired).decode(originalRef)).isInstanceOf(RequestFailure.class);
        assertThatThrownBy(() -> new EncryptedPageCursors(retired, CLOCK).read(originalPage, "scope"))
                .isInstanceOf(RegistryProblem.class);
    }

    @Test
    void newAndOldWritersOverlapAndRejectModificationAndExpiredPages() {
        CorporateKeys old = keys("v1", true);
        CorporateKeys rotated = keys(LONG_ID, true);
        EncryptedClientReferences first = new EncryptedClientReferences(old);
        EncryptedClientReferences next = new EncryptedClientReferences(rotated);
        String ref = next.encode(CLIENT);
        assertThat(ref).startsWith("c2_A256GCMSIV_").isNotEqualTo(next.encode(CLIENT));
        assertThat(first.decode(ref)).isEqualTo(CLIENT);
        assertThat(next.decode(first.encode(CLIENT))).isEqualTo(CLIENT);
        for (String modified : new String[]{ref.replace("A256GCMSIV", "A256GCM"), ref.replace(LONG_ID, "v1"),
                ref.replace(LONG_ID, "missing"), ref + "=", "c2_A256GCM_v1_X"}) {
            assertThatThrownBy(() -> next.decode(modified)).isInstanceOf(RequestFailure.class);
        }
        EncryptedPageCursors pages = new EncryptedPageCursors(rotated, CLOCK);
        String page = pages.write(POSITION, "scope");
        assertThat(page).startsWith("p2_A256GCMSIV_").hasSizeLessThanOrEqualTo(128);
        assertThat(new EncryptedPageCursors(old, CLOCK).read(page, "scope")).isEqualTo(POSITION);
        assertThatThrownBy(() -> pages.read(page, "other")).isInstanceOf(RegistryProblem.class);
        Clock later = Clock.fixed(NOW.plusSeconds(900), ZoneOffset.UTC);
        assertThatThrownBy(() -> new EncryptedPageCursors(rotated, later).read(page, "scope")).isInstanceOf(RegistryProblem.class);
    }

    @Test
    void authenticatesReceiptMetadataRowBindingAndFingerprintThroughKeyRotation() {
        Identity id = new Identity("bank", "REGISTER", "key", new byte[32]);
        ReceiptCipher old = new ReceiptCipher(keys("v1", true));
        ReceiptCipher overlap = new ReceiptCipher(keys(LONG_ID, true));
        ReceiptCipher retired = new ReceiptCipher(keys(LONG_ID, false));
        byte[] response = "private data".getBytes(StandardCharsets.UTF_8);
        Snapshot sealed = old.seal(id, response);
        assertThat(sealed.response()).isNotEqualTo(response);
        assertThatThrownBy(() -> retired.open(id, sealed)).isInstanceOf(IllegalStateException.class);
        Snapshot updated = overlap.seal(id, overlap.open(id, sealed));
        assertThat(retired.open(id, updated)).isEqualTo(response);
        assertThatThrownBy(() -> overlap.open(new Identity("other", "REGISTER", "key", new byte[32]), updated))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> overlap.open(new Identity("bank", "REGISTER", "key", new byte[]{1}), updated))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> overlap.open(id, new Snapshot((short) 2, "A256GCM", LONG_ID, updated.response())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> overlap.open(id, new Snapshot((short) 1, "A256GCMSIV", LONG_ID, updated.response())))
                .isInstanceOf(IllegalStateException.class);
        updated.response()[0] ^= 1;
        assertThatThrownBy(() -> overlap.open(id, updated)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsMisconfigurationAndKeepsSecretsOutOfDiagnostics() {
        CorporateCryptoProperties empty = new CorporateCryptoProperties(null, null, null);
        assertThatThrownBy(() -> new CorporateKeys(empty, secret(1), secret(1), secret(3)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CorporateKeys(empty, secret(1), "", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys("missing", true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ring("v1", 4).toString()).doesNotContain(secret(4));
        for (Key key : new Key[]{new Key("bogus", secret(3)), new Key("A256GCM", "QQ==")}) {
            Ring invalid = new Ring("kid", Map.of("kid", key));
            assertThatThrownBy(() -> new CorporateKeys(new CorporateCryptoProperties(null, null, invalid), secret(1), "", ""))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static CorporateKeys keys(String active, boolean keepOriginal) {
        return new CorporateKeys(new CorporateCryptoProperties(ring(active, 4), ring(active, 5), ring(active, 6)),
                keepOriginal ? secret(1) : "", keepOriginal ? secret(2) : "", keepOriginal ? secret(3) : "");
    }

    private static Ring ring(String active, int value) {
        return new Ring(active, Map.of(LONG_ID, new Key("A256GCMSIV", secret(value))));
    }

    private static String secret(int seed) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) seed);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] id(ByteBuffer payload) {
        return payload.putLong(CLIENT.getMostSignificantBits()).putLong(CLIENT.getLeastSignificantBits()).array();
    }

    private static String legacy(String secret, String scope, byte[] payload) throws Exception {
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Base64.getDecoder().decode(secret), "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
        byte[] bytes = ByteBuffer.allocate(payload.length + 28).put(nonce).put(cipher.doFinal(payload)).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
