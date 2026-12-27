package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

/** state is one of PENDING, ACTIVE, SUSPENDED, CLOSED. */
public record UpdateClientStateRequest(@Min(1) long expectedRevision, @NotNull String state) { }
