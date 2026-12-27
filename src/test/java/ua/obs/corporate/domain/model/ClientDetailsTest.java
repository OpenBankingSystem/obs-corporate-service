package ua.obs.corporate.domain.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static org.assertj.core.api.Assertions.*;

class ClientDetailsTest {
    static final ClientIdentifier EDRPOU = new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001");
    static final ClientBankReference BANK = new ClientBankReference("bank", "client-1");
    static final ClientEconomicActivity SOFTWARE = new ClientEconomicActivity("62.01", "Програмування");

    @Test
    void acceptsCompleteDetailsAndKeepsAnImmutableActivityList() {
        List<ClientEconomicActivity> additional = new ArrayList<>(List.of(new ClientEconomicActivity("62.02", "Консультування")));
        ClientDetails details = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ Приклад", "Приклад", EDRPOU, BANK, true, "type",
                "office@example.test", "+380441234567", new ClientRegistration("1", LocalDate.of(2020, 2, 29), "Київ"),
                new ClientTaxation("0000000001", "tax-1", LocalDate.of(9999, 12, 31)),
                new ClientAddress("UA", "Київська", "Київ", null, "01001", "Хрещатик", "1"), null, SOFTWARE, additional);
        additional.clear();
        assertThat(details.additionalActivities()).hasSize(1);
        assertThatThrownBy(() -> details.additionalActivities().add(SOFTWARE)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void requiresNamesIdentityAndActivityListWithinLimits() {
        invalid(() -> details(null, "office@example.test", List.of()));
        invalid(() -> details(" \t", "office@example.test", List.of()));
        invalid(() -> details("x".repeat(256), "office@example.test", List.of()));
        invalid(() -> details("ТОВ\0", "office@example.test", List.of()));
        invalid(() -> new ClientDetails(null, "ТОВ", null, EDRPOU, BANK, true, null, null, null, null, null, null, null, null, List.of()));
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, null, BANK, true, null, null, null, null, null, null, null, null, List.of()));
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, EDRPOU, null, true, null, null, null, null, null, null, null, null, List.of()));
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, EDRPOU, BANK, true, null, null, null, null, null, null, null, null, null));
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, EDRPOU, BANK, true, "x".repeat(33), null, null, null, null, null, null, null, List.of()));
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, EDRPOU, BANK, true, null, null, "1".repeat(33), null, null, null, null, null, List.of()));
        invalid(() -> details("ТОВ", null, Collections.nCopies(101, SOFTWARE)));
        invalid(() -> details("ТОВ", null, Arrays.asList(SOFTWARE, null)));
    }

    @Test
    void economicActivityCodeIsUniqueAcrossPrimaryAndAdditional() {
        invalid(() -> new ClientDetails(ClientKind.JOINT_STOCK, "ТОВ", null, EDRPOU, BANK, true, null, null, null, null, null, null, null,
                SOFTWARE, List.of(new ClientEconomicActivity("62.01", "Інша назва"))));
        invalid(() -> details("ТОВ", null, List.of(new ClientEconomicActivity("A", "Перша"), new ClientEconomicActivity("A", "Друга"))));
        invalid(() -> new ClientEconomicActivity("6".repeat(26), "Назва"));
        invalid(() -> new ClientEconomicActivity("62.01", " "));
    }

    @Test
    void emailMustBeAnAddressWhenPresent() {
        for (String email : List.of("office@example.test", "a@b", "first.last+tag@пошта.укр", "user@[192.0.2.1]", ""))
            assertThat(details("ТОВ", email, List.of()).email()).isEqualTo(email);
        for (String email : List.of("office", "@example.test", "office@", "of fice@example.test", ".office@example.test",
                "office..desk@example.test", "office@exa..mple.test", "office@-example.test", "x".repeat(65) + "@example.test",
                "a@" + "b".repeat(254)))
            invalid(() -> details("ТОВ", email, List.of()));
    }

    @Test
    void identifierFollowsItsScheme() {
        assertThat(new ClientIdentifier("UA", BusinessIdentifierScheme.TAX_NUMBER, "0000000001").value()).isEqualTo("0000000001");
        assertThat(new ClientIdentifier("PL", BusinessIdentifierScheme.FOREIGN_REGISTRATION, "KRS 0000123456").scheme())
                .isEqualTo(BusinessIdentifierScheme.FOREIGN_REGISTRATION);
        invalid(() -> new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "1234567"));
        invalid(() -> new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "1234567X"));
        invalid(() -> new ClientIdentifier("UA", BusinessIdentifierScheme.TAX_NUMBER, "00000000001"));
        invalid(() -> new ClientIdentifier("ua", BusinessIdentifierScheme.PASSPORT, "АА123456"));
        invalid(() -> new ClientIdentifier("UA", null, "АА123456"));
        invalid(() -> new ClientIdentifier("UA", BusinessIdentifierScheme.PASSPORT, "x".repeat(101)));
    }

    @Test
    void addressesReferencesAndDatesStayWithinStoredLimits() {
        invalid(() -> new ClientAddress("UKR", null, null, null, null, null, null));
        invalid(() -> new ClientAddress(null, null, null, null, null, null, null));
        invalid(() -> new ClientAddress("UA", null, "x".repeat(101), null, null, null, null));
        invalid(() -> new ClientAddress("UA", null, null, null, "0".repeat(21), null, null));
        invalid(() -> new ClientAddress("UA", null, null, null, null, null, "1\0"));
        invalid(() -> new ClientBankReference("", "client-1"));
        invalid(() -> new ClientBankReference("bank", "x".repeat(101)));
        invalid(() -> new ClientRegistration(null, LocalDate.of(10000, 1, 1), null));
        invalid(() -> new ClientRegistration(null, LocalDate.of(0, 1, 1), null));
        invalid(() -> new ClientTaxation("1".repeat(21), null, null));
        assertThat(new ClientRegistration(null, null, null).date()).isNull();
    }

    private static ClientDetails details(String legalName, String email, List<ClientEconomicActivity> additional) {
        return new ClientDetails(ClientKind.LIMITED_LIABILITY, legalName, null, EDRPOU, BANK, true, null, email, null,
                null, null, null, null, null, additional);
    }

    private static void invalid(Supplier<?> construction) {
        assertThatThrownBy(construction::get).isInstanceOfSatisfying(RegistryProblem.class,
                problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST));
    }
}
