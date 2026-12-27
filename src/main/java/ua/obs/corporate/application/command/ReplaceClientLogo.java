package ua.obs.corporate.application.command;

/** Raw upload; the image rules are applied by the domain when the command is handled. */
public record ReplaceClientLogo(long expectedRevision, String mediaType, byte[] content) { }
