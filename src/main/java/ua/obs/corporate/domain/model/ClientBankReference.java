package ua.obs.corporate.domain.model;

/**
 * Client identifier in an upstream banking system, scoped by that provider.
 */
public record ClientBankReference(String providerCode, String bankClientId) {
    public ClientBankReference {
        Require.text(providerCode, 64);
        Require.text(bankClientId, 100);
    }
}
