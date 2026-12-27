package ua.obs.corporate.infrastructure.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("corporate.http.dependencies")
public record HttpDependencyProperties(String clientAuth, String clientPermissions, String bankAuth,
                                       String bankPermissions, String certificate, String privateKey, String ca) {
}
