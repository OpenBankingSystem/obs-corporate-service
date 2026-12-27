package ua.obs.corporate.domain.model;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Card details. An economic activity code appears at most once across the primary and additional activities. */
public record ClientDetails(ClientKind kind, String legalName, String shortName, ClientIdentifier identifier,
                            ClientBankReference bankReference, boolean resident, String bankTypeCode, String email, String phone,
                            ClientRegistration registration, ClientTaxation taxation,
                            ClientAddress legalAddress, ClientAddress postalAddress, ClientEconomicActivity primaryActivity,
                            List<ClientEconomicActivity> additionalActivities) {

    public ClientDetails {
        Require.present(kind);
        Require.text(legalName, 255);
        Require.optionalText(shortName, 255);
        Require.present(identifier);
        Require.present(bankReference);
        Require.optionalText(bankTypeCode, 32);
        Require.email(email);
        Require.optionalText(phone, 32);
        Require.present(additionalActivities);
        if (additionalActivities.size() > 100 || additionalActivities.stream().anyMatch(Objects::isNull)) throw Require.invalid();
        additionalActivities = List.copyOf(additionalActivities);
        Set<String> codes = new HashSet<>();
        if (primaryActivity != null) codes.add(primaryActivity.code());
        for (ClientEconomicActivity activity : additionalActivities) {
            if (!codes.add(activity.code())) throw Require.invalid();
        }
    }

    public ClientDetails withPhone(String replacement) {
        return new ClientDetails(kind, legalName, shortName, identifier, bankReference, resident, bankTypeCode, email, replacement,
                registration, taxation, legalAddress, postalAddress, primaryActivity, additionalActivities);
    }
}
