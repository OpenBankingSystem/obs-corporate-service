package ua.obs.corporate.web.response;

/** kind and state are the registry names; logo is null when the client has none. */
public record ClientSummaryResponse(String kind, String legalName, String shortName, String state, boolean resident,
                                    String description, LogoResponse logo) { }
