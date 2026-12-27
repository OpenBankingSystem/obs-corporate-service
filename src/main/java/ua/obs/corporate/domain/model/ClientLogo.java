package ua.obs.corporate.domain.model;

/** Logo metadata kept on the card; digest is the lowercase hex SHA-256 of the image, which is stored separately. */
public record ClientLogo(String mediaType, int size, String digest) { }
