package ua.obs.corporate.web.response;

public record ClientContactsResponse(String email, String phone, String website, AddressResponse legalAddress,
                                     AddressResponse postalAddress) { }
