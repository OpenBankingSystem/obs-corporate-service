package ua.obs.corporate.domain.model;

import java.time.LocalDate;

public record ClientTaxation(String taxId, String registrationNumber, LocalDate registrationDate) {
    public ClientTaxation {
        Require.optionalText(taxId, 20);
        Require.optionalText(registrationNumber, 100);
        Require.calendarDate(registrationDate);
    }
}
