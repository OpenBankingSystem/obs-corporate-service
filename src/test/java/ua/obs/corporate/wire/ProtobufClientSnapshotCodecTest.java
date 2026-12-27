package ua.obs.corporate.wire;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.domain.model.*;

import static org.assertj.core.api.Assertions.*;

class ProtobufClientSnapshotCodecTest {
    private final ClientWireMapper mapper = new ClientWireMapper();
    private final ProtobufClientSnapshotCodec codec = new ProtobufClientSnapshotCodec(mapper);

    @Test
    void replaysCompleteSnapshotExactlyWithoutNormalizingStoredValues() {
        ClientDetails details = new ClientDetails(ClientKind.JOINT_STOCK, " ТОВ Приклад ", "", new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001"),
                new ClientBankReference("bank", "client-1"), false, "type", "office@example.test", " ",
                new ClientRegistration("registration-1", null, ""), new ClientTaxation(null, "tax-1", LocalDate.of(2020, 2, 29)),
                new ClientAddress("UA", "", "Київ", null, "01001", " Хрещатик ", "1"), new ClientAddress("PL", null, null, null, null, null, null),
                new ClientEconomicActivity("62.01", "Програмування"),
                List.of(new ClientEconomicActivity("62.02", " Консультування "), new ClientEconomicActivity("63.11", "Обробка даних")));
        Client client = new Client(UUID.fromString("019d0100-0000-7000-8000-000000000001"), details, ClientState.CLOSED, 7,
                Instant.parse("2026-01-02T03:04:05.123456Z"), Instant.parse("2026-02-03T04:05:06.654321Z"), Instant.parse("2026-02-03T04:05:06.654321Z"),
                new ClientLogo("image/png", 2048, "a".repeat(64)),
                new ClientPresentation("https://приклад.укр/про-нас?lang=uk", "Перший рядок\nДругий рядок\tз табуляцією"));

        assertThat(codec.decode(codec.encode(client))).isEqualTo(client);
    }

    @Test
    void replaysSnapshotWithoutOptionalData() {
        ClientDetails details = new ClientDetails(ClientKind.SOLE_PROPRIETOR, "ФОП Приклад", null, new ClientIdentifier("UA", BusinessIdentifierScheme.TAX_NUMBER, "0000000001"),
                new ClientBankReference("bank", "client-2"), true, null, null, null, null, null, null, null, null, List.of());
        Client client = new Client(UUID.fromString("019d0100-0000-7000-8000-000000000002"), details, ClientState.PENDING, 1,
                Instant.parse("2026-01-02T03:04:05Z"), Instant.parse("2026-01-02T03:04:05Z"), null, null, ClientPresentation.NONE);

        assertThat(codec.decode(codec.encode(client))).isEqualTo(client);
    }

    @Test
    void replaysPartialPresentation() {
        ClientDetails details = new ClientDetails(ClientKind.OTHER_LEGAL_ENTITY, "Громадська організація", null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000003"), new ClientBankReference("bank", "client-3"),
                true, null, null, null, null, null, null, null, null, List.of());
        Client client = new Client(UUID.fromString("019d0100-0000-7000-8000-000000000003"), details, ClientState.ACTIVE, 2,
                Instant.parse("2026-01-02T03:04:05Z"), Instant.parse("2026-01-03T03:04:05Z"), null, null,
                new ClientPresentation(null, "Лише опис"));

        assertThat(codec.decode(codec.encode(client))).isEqualTo(client);
    }

    @Test
    void rejectsCorruptReceipt() {
        assertThatThrownBy(() -> codec.decode(new byte[] {(byte) 0xff})).isInstanceOf(IllegalStateException.class);
    }
}
