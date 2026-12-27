package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

import java.time.LocalDate;

public record TaxationRequest(@Size(max = 20) @Pattern(regexp = "[^\\x00]*") String taxId,
                              @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String registrationNumber,
                              LocalDate registrationDate) { }
