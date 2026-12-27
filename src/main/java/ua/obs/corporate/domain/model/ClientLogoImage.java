package ua.obs.corporate.domain.model;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

import ua.obs.corporate.domain.exception.RegistryProblem;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST;

/** Raster logo displayed by the channels. SVG is not accepted because it can carry script. */
public final class ClientLogoImage {
    public static final int MAX_SIZE = 512 * 1024;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

    private final String mediaType;
    private final byte[] content;

    private ClientLogoImage(String mediaType, byte[] content) {
        this.mediaType = mediaType;
        this.content = content;
    }

    /** The declared media type must match the image signature; parameters such as charset are ignored. */
    public static ClientLogoImage of(String declaredType, byte[] content) {
        if (declaredType == null || content == null || content.length == 0 || content.length > MAX_SIZE)
            throw new RegistryProblem(INVALID_REQUEST);
        String mediaType = declaredType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!mediaType.equals(detect(content))) throw new RegistryProblem(INVALID_REQUEST);
        return new ClientLogoImage(mediaType, content.clone());
    }

    public String mediaType() {
        return mediaType;
    }

    public byte[] content() {
        return content.clone();
    }

    public ClientLogo metadata() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            return new ClientLogo(mediaType, content.length, HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Cannot digest client logo", ex);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClientLogoImage that && mediaType.equals(that.mediaType) && Arrays.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        return 31 * mediaType.hashCode() + Arrays.hashCode(content);
    }

    @Override
    public String toString() {
        return "ClientLogoImage[mediaType=" + mediaType + ", size=" + content.length + "]";
    }

    private static String detect(byte[] content) {
        if (startsWith(content, 0, PNG)) return "image/png";
        if (startsWith(content, 0, JPEG)) return "image/jpeg";
        if (startsWith(content, 0, RIFF) && startsWith(content, 8, WEBP)) return "image/webp";
        return null;
    }

    private static boolean startsWith(byte[] content, int offset, byte[] signature) {
        return content.length >= offset + signature.length
                && Arrays.equals(content, offset, offset + signature.length, signature, 0, signature.length);
    }
}
