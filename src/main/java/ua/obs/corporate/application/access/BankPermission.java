package ua.obs.corporate.application.access;

/**
 * Bank staff entitlements decided by the bank policy service; a company role never grants them.
 */
public enum BankPermission implements Permission {
    ADMIN("CORPORATE_BANK_ADMIN", "ACCESS"),
    LIST_ALL("CORPORATE_CLIENT_LIST_ALL", "READ"),
    CLIENT_READ("CORPORATE_CLIENT_READ", "READ"),
    DETAILS_UPDATE("CORPORATE_DETAILS_UPDATE", "UPDATE"),
    STATE_CHANGE("CORPORATE_STATE_CHANGE", "UPDATE");

    private final String featureCode;
    private final String action;

    BankPermission(String featureCode, String action) {
        this.featureCode = featureCode;
        this.action = action;
    }

    @Override
    public String featureCode() {
        return featureCode;
    }

    @Override
    public String action() {
        return action;
    }
}
