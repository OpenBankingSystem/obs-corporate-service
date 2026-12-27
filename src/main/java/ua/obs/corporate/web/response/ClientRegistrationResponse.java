package ua.obs.corporate.web.response;

public record ClientRegistrationResponse(IdentifierResponse identifier, StateRegistrationResponse registration,
                                         TaxationResponse taxation) { }
