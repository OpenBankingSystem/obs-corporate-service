package ua.obs.corporate.web.response;

public record AddressResponse(String countryCode, String region, String city, String fullAddress, String postalCode,
                              String street, String building) { }
