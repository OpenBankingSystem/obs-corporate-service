package ua.obs.corporate.domain.model;

/** Code and name, independent of a specific classification system. */
public record ClientEconomicActivity(String code, String name) {
    public ClientEconomicActivity {
        Require.text(code, 25);
        Require.text(name, 255);
    }
}
