package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

public record EconomicActivityRequest(@NotBlank @Size(max = 25) @Pattern(regexp = "[^\\x00]*") String code,
                                      @NotBlank @Size(max = 255) @Pattern(regexp = "[^\\x00]*") String name) { }
