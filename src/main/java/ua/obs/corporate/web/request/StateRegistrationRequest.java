package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

import java.time.LocalDate;

public record StateRegistrationRequest(@Size(max = 255) @Pattern(regexp = "[^\\x00]*") String number, LocalDate date,
                                       @Size(max = 255) @Pattern(regexp = "[^\\x00]*") String place) { }
