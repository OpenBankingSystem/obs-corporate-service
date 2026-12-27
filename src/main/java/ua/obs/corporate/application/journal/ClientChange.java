package ua.obs.corporate.application.journal;

/** The name is the receipt operation and the local history action; the audit names follow the central audit contract. */
public enum ClientChange {
    REGISTER("CLIENT_REGISTERED", "CREATE"),
    REPLACE_DETAILS("CLIENT_DETAILS_REPLACED", "UPDATE"),
    CHANGE_STATE("CLIENT_STATE_CHANGED", "UPDATE"),
    REPLACE_LOGO("CLIENT_LOGO_REPLACED", "UPDATE"),
    REMOVE_LOGO("CLIENT_LOGO_REMOVED", "UPDATE"),
    REPLACE_PRESENTATION("CLIENT_PRESENTATION_REPLACED", "UPDATE");

    private final String auditAction;
    private final String auditOperation;

    ClientChange(String auditAction, String auditOperation) {
        this.auditAction = auditAction;
        this.auditOperation = auditOperation;
    }

    public String auditAction() {
        return auditAction;
    }

    public String auditOperation() {
        return auditOperation;
    }
}
