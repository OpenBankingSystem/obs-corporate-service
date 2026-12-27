package ua.obs.corporate.application.command;

/** Full replacement of the self-service fields: an absent value clears the stored one. */
public record ReplaceClientPresentation(long expectedRevision, String phone, String website, String description) { }
