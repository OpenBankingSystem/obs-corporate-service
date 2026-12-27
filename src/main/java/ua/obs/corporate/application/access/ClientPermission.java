package ua.obs.corporate.application.access;

/**
 * Corporate's catalogue for users of a company. Corporate defines and enforces these pairs; the access service stores
 * which roles and memberships grant them. Only non-critical presentation can be edited: registry details, identifiers
 * and the card state stay with the bank. Each edit also requires DETAILS_READ, since the response shows the card.
 */
public enum ClientPermission implements Permission {
    DETAILS_READ("CORPORATE_DETAILS_READ", "READ", "Перегляд картки компанії",
            "Реквізити, контакти, види діяльності, опис і логотип компанії"),
    LOGO_UPDATE("CORPORATE_LOGO_UPDATE", "UPDATE", "Зміна логотипу", "Завантаження, заміна та видалення логотипу компанії"),
    PHONE_UPDATE("CORPORATE_PHONE_UPDATE", "UPDATE", "Зміна номера телефону", "Контактний номер телефону компанії"),
    WEBSITE_UPDATE("CORPORATE_WEBSITE_UPDATE", "UPDATE", "Зміна веб-сайту", "Адреса веб-сайту компанії"),
    DESCRIPTION_UPDATE("CORPORATE_DESCRIPTION_UPDATE", "UPDATE", "Зміна опису", "Опис компанії та її діяльності");

    /** Incremented whenever a pair is added, removed or changes meaning. */
    public static final int CATALOGUE_VERSION = 1;

    private final String featureCode;
    private final String action;
    private final String title;
    private final String description;

    ClientPermission(String featureCode, String action, String title, String description) {
        this.featureCode = featureCode;
        this.action = action;
        this.title = title;
        this.description = description;
    }

    @Override
    public String featureCode() {
        return featureCode;
    }

    @Override
    public String action() {
        return action;
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }
}
