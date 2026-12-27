package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

public record AddressRequest(@NotBlank @Pattern(regexp = "[A-Z]{2}") String countryCode,
        @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String region,
        @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String city,
        @Size(max = 1000) @Pattern(regexp = "[^\\x00]*") String fullAddress,
        @Size(max = 20) @Pattern(regexp = "[^\\x00]*") String postalCode,
        @Size(max = 255) @Pattern(regexp = "[^\\x00]*") String street,
        @Size(max = 50) @Pattern(regexp = "[^\\x00]*") String building) { }
