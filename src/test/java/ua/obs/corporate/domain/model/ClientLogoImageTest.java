package ua.obs.corporate.domain.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static org.assertj.core.api.Assertions.*;

class ClientLogoImageTest {
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
    static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 16, 'J', 'F', 'I', 'F'};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Test
    void acceptsRasterImagesWhoseSignatureMatchesTheDeclaredType() {
        assertThat(ClientLogoImage.of("image/png", PNG).mediaType()).isEqualTo("image/png");
        assertThat(ClientLogoImage.of("image/jpeg", JPEG).mediaType()).isEqualTo("image/jpeg");
        assertThat(ClientLogoImage.of("image/webp", WEBP).mediaType()).isEqualTo("image/webp");
        assertThat(ClientLogoImage.of(" Image/PNG; charset=binary", PNG).mediaType()).isEqualTo("image/png");
    }

    @Test
    void rejectsMismatchedScriptableEmptyAndOversizedContent() {
        assertInvalid("image/jpeg", PNG);
        assertInvalid("image/png", WEBP);
        assertInvalid("image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8));
        assertInvalid("image/png", new byte[0]);
        assertInvalid(null, PNG);
        assertInvalid("image/png", null);
        byte[] oversized = Arrays.copyOf(PNG, ClientLogoImage.MAX_SIZE + 1);
        assertInvalid("image/png", oversized);
        assertThat(ClientLogoImage.of("image/png", Arrays.copyOf(PNG, ClientLogoImage.MAX_SIZE)).metadata().size())
                .isEqualTo(ClientLogoImage.MAX_SIZE);
    }

    @Test
    void metadataDescribesTheExactImage() throws Exception {
        ClientLogo logo = ClientLogoImage.of("image/png", PNG).metadata();
        assertThat(logo.mediaType()).isEqualTo("image/png");
        assertThat(logo.size()).isEqualTo(PNG.length);
        assertThat(logo.digest()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PNG)));
    }

    @Test
    void contentCannotBeChangedFromOutside() {
        byte[] source = PNG.clone();
        ClientLogoImage image = ClientLogoImage.of("image/png", source);
        source[15] = 'X';
        image.content()[14] = 'X';
        assertThat(image.content()).isEqualTo(PNG);
    }

    private static void assertInvalid(String mediaType, byte[] content) {
        assertThatThrownBy(() -> ClientLogoImage.of(mediaType, content)).isInstanceOfSatisfying(RegistryProblem.class,
                problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST));
    }
}
