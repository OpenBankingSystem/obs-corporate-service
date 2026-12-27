package ua.obs.corporate.application.command;

import java.util.List;

import ua.obs.corporate.domain.model.ClientAddress;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientEconomicActivity;
import ua.obs.corporate.domain.model.ClientRegistration;
import ua.obs.corporate.domain.model.ClientTaxation;

/** Details a bank manager may edit. Absent optional values clear the stored ones: this is a full replacement. */
public record ClientDetailsChange(String legalName, String shortName, boolean resident, String bankTypeCode,
                                  String email, String phone, ClientRegistration registration, ClientTaxation taxation,
                                  ClientAddress legalAddress, ClientAddress postalAddress,
                                  ClientEconomicActivity primaryActivity, List<ClientEconomicActivity> additionalActivities) {

    /** Kind, business identifier and bank reference always come from the stored card. */
    public ClientDetails applyTo(ClientDetails original) {
        return new ClientDetails(original.kind(), legalName, shortName, original.identifier(), original.bankReference(), resident,
                bankTypeCode, email, phone, registration, taxation, legalAddress, postalAddress, primaryActivity, additionalActivities);
    }
}
