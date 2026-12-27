package ua.obs.corporate.application.command;

import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientState;

/** A null kind or state means no filter; pageToken is empty for the first page. */
public record BrowseClients(int pageSize, String pageToken, ClientKind kind, ClientState state) { }
