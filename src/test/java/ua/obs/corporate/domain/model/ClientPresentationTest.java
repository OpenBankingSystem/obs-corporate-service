package ua.obs.corporate.domain.model;

import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static org.assertj.core.api.Assertions.*;

class ClientPresentationTest {
    @Test
    void websiteIsAnAbsoluteHttpAddress() {
        for (String website : List.of("https://example.test", "http://example.test:8080/about?lang=uk#team", "HTTPS://Example.Test",
                "https://приклад.укр/про-нас"))
            assertThat(new ClientPresentation(website, null).website()).isEqualTo(website);
        for (String website : List.of("javascript:alert(1)", "ftp://example.test", "example.test", "//example.test", "https://",
                "https://user:secret@example.test", "https://exa mple.test", "https://example.test/\n", "https://" + "a".repeat(248)))
            invalid(() -> new ClientPresentation(website, null));
    }

    @Test
    void descriptionKeepsLineBreaksWithinTheLimit() {
        assertThat(new ClientPresentation(null, "Рядок 1\r\nРядок 2\tтаб").description()).contains("\n");
        assertThat(new ClientPresentation(null, "д".repeat(2000)).description()).hasSize(2000);
        invalid(() -> new ClientPresentation(null, "д".repeat(2001)));
        invalid(() -> new ClientPresentation(null, " \n "));
        invalid(() -> new ClientPresentation(null, "дзвінок\u0007"));
        invalid(() -> new ClientPresentation(null, "nul\0"));
        assertThat(ClientPresentation.NONE).isEqualTo(new ClientPresentation(null, null));
    }

    private static void invalid(Supplier<?> construction) {
        assertThatThrownBy(construction::get).isInstanceOfSatisfying(RegistryProblem.class,
                problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST));
    }
}
