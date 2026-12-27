package ua.obs.corporate.domain.model;

public record ClientAddress(String countryCode, String region, String city, String fullAddress, String postalCode,
                            String street, String building) {
    public ClientAddress {
        Require.countryCode(countryCode);
        Require.optionalText(region, 100);
        Require.optionalText(city, 100);
        Require.optionalText(fullAddress, 1000);
        Require.optionalText(postalCode, 20);
        Require.optionalText(street, 255);
        Require.optionalText(building, 50);
    }
}
