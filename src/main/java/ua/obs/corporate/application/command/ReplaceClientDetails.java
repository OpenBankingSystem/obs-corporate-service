package ua.obs.corporate.application.command;

public record ReplaceClientDetails(long expectedRevision, ClientDetailsChange details) { }
