package ua.obs.corporate.domain.model;

/**
 * How the company presents itself in the channels; maintained by the company's own users, not by registry updates.
 * The website is an absolute http(s) address, so the channels can render it as a link safely.
 */
public record ClientPresentation(String website, String description) {
    public static final ClientPresentation NONE = new ClientPresentation(null, null);

    public ClientPresentation {
        Require.website(website);
        Require.description(description);
    }
}
