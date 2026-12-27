package ua.obs.corporate.web.response;

import java.time.Instant;

/** logo is null when the client has none; presentation is maintained by the company itself. */
public record BankClientResponse(String clientRef, BankClientDetailsResponse details, String state, long revision,
                                 Instant createdAt, Instant updatedAt, LogoResponse logo, PresentationResponse presentation) { }
