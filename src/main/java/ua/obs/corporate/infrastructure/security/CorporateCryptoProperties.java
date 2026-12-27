package ua.obs.corporate.infrastructure.security;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Each purpose has one write key and any number of read keys. Secrets come from external configuration. */
@ConfigurationProperties("corporate.crypto")
public record CorporateCryptoProperties(Ring cursors, Ring references, Ring receipts) {
    public record Ring(String active, Map<String, Key> keys) { }

    public record Key(String algorithm, String secret) {
        @Override public String toString() { return "Key[algorithm=" + algorithm + ", secret=REDACTED]"; }
    }
}
