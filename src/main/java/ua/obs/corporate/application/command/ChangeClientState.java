package ua.obs.corporate.application.command;

import ua.obs.corporate.domain.model.ClientState;

public record ChangeClientState(long expectedRevision, ClientState state) { }
