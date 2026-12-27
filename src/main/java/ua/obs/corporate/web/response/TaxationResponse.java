package ua.obs.corporate.web.response;

import java.time.LocalDate;

public record TaxationResponse(String taxId, String registrationNumber, LocalDate registrationDate) { }
