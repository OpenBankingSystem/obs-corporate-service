package ua.obs.corporate.domain.model;

/** Business identifier; leading zeroes are significant. EDRPOU has 8 digits and a tax number 10. */
public record ClientIdentifier(String countryCode, BusinessIdentifierScheme scheme, String value) {
    public ClientIdentifier {
        Require.countryCode(countryCode);
        Require.present(scheme);
        Require.text(value, 100);
        if ((scheme == BusinessIdentifierScheme.EDRPOU && !value.matches("[0-9]{8}"))
                || (scheme == BusinessIdentifierScheme.TAX_NUMBER && !value.matches("[0-9]{10}"))) throw Require.invalid();
    }
}
