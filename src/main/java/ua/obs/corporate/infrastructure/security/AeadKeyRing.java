package ua.obs.corporate.infrastructure.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import ua.obs.corporate.infrastructure.security.CorporateCryptoProperties.Key;
import ua.obs.corporate.infrastructure.security.CorporateCryptoProperties.Ring;

/** The key configuration selects the JCA transformation. Input metadata can only match that binding. */
final class AeadKeyRing {
    private enum Suite { A256GCM, A256GCMSIV }

    // Never change provider ordering for JSSE, JWT or other users of JCA in the process.
    private static final class SivProvider {
        static final BouncyCastleProvider INSTANCE = new BouncyCastleProvider();
    }

    private record Material(Suite suite, SecretKeySpec key) { }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private final Map<String, Material> keys = new HashMap<>();
    private final String active;

    AeadKeyRing(Ring ring, String original, Set<String> distinct) {
        if (!original.isEmpty()) add("v1", new Key("A256GCM", original), distinct);
        if (ring != null && ring.keys() != null)
            ring.keys().forEach((id, entry) -> add(id, entry, distinct));
        active = ring == null || ring.active() == null ? "v1" : ring.active();
        if (!keys.containsKey(active)) throw new IllegalArgumentException("Missing active corporate encryption key");
    }

    private void add(String id, Key entry, Set<String> distinct) {
        if (!id.matches("[a-z0-9][a-z0-9-]{0,23}") || keys.containsKey(id)
                || entry == null || entry.secret() == null || entry.algorithm() == null)
            throw new IllegalArgumentException("Invalid corporate key configuration");
        Suite suite = Suite.valueOf(entry.algorithm());
        byte[] raw = Base64.getDecoder().decode(entry.secret());
        if (raw.length != 32 || !distinct.add(Base64.getEncoder().encodeToString(raw)))
            throw new IllegalArgumentException("Each corporate key requires 32 independent bytes");
        keys.put(id, new Material(suite, new SecretKeySpec(raw, "AES")));
    }

    String activeId() { return active; }
    String algorithm() { return algorithm(active); }
    String algorithm(String id) { return keys.get(id).suite().name(); }
    Set<String> ids() { return Set.copyOf(keys.keySet()); }

    byte[] seal(byte[] plaintext, byte[] aad) throws GeneralSecurityException {
        return seal(active, plaintext, aad);
    }

    byte[] seal(String id, byte[] plaintext, byte[] aad) throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        Cipher cipher = cipher(Cipher.ENCRYPT_MODE, id, algorithm(id), nonce, aad);
        return ByteBuffer.allocate(NONCE_BYTES + plaintext.length + TAG_BYTES)
                .put(nonce).put(cipher.doFinal(plaintext)).array();
    }

    byte[] open(String id, String algorithm, byte[] packed, byte[] aad) throws GeneralSecurityException {
        if (packed.length < NONCE_BYTES + TAG_BYTES) throw new GeneralSecurityException();
        Cipher cipher = cipher(Cipher.DECRYPT_MODE, id, algorithm, packed, aad);
        return cipher.doFinal(packed, NONCE_BYTES, packed.length - NONCE_BYTES);
    }

    private Cipher cipher(int mode, String id, String algorithm, byte[] nonce, byte[] aad) throws GeneralSecurityException {
        Material key = keys.get(id);
        if (key == null || !key.suite().name().equals(algorithm)) throw new GeneralSecurityException();
        Cipher cipher = switch (key.suite()) {
            case A256GCM -> Cipher.getInstance("AES/GCM/NoPadding");
            case A256GCMSIV -> Cipher.getInstance("AES/GCM-SIV/NoPadding", SivProvider.INSTANCE);
        };
        cipher.init(mode, key.key(), new GCMParameterSpec(128, nonce, 0, NONCE_BYTES));
        cipher.updateAAD(aad);
        return cipher;
    }

    String token(String prefix, String scope, byte[] plaintext) throws GeneralSecurityException {
        String header = prefix + "_" + algorithm() + "_" + active + "_";
        byte[] sealed = seal(plaintext, tokenContext(header, scope));
        return header + Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
    }

    byte[] readToken(String token, String prefix, String scope, int plaintextBytes) throws GeneralSecurityException {
        if (token.length() > 128) throw new GeneralSecurityException();
        String[] parts = token.split("_", 4);
        if (parts.length != 4 || !prefix.equals(parts[0])) throw new GeneralSecurityException();
        String header = token.substring(0, token.length() - parts[3].length());
        return open(parts[2], parts[1], decode(parts[3], plaintextBytes), tokenContext(header, scope));
    }

    private byte[] tokenContext(String header, String scope) {
        return ("obs-corporate:" + header + ":" + scope).getBytes(StandardCharsets.UTF_8);
    }

    byte[] readLegacy(String token, String context, int plaintextBytes) throws GeneralSecurityException {
        return open("v1", "A256GCM", decode(token, plaintextBytes), context.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] decode(String token, int plaintextBytes) throws GeneralSecurityException {
        byte[] packed = Base64.getUrlDecoder().decode(token);
        if (packed.length != NONCE_BYTES + plaintextBytes + TAG_BYTES
                || !Base64.getUrlEncoder().withoutPadding().encodeToString(packed).equals(token))
            throw new GeneralSecurityException();
        return packed;
    }
}
