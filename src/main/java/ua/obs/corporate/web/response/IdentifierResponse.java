package ua.obs.corporate.web.response;

/** scheme is EDRPOU, TAX_NUMBER, PASSPORT or FOREIGN_REGISTRATION. */
public record IdentifierResponse(String countryCode, String scheme, String value) { }
