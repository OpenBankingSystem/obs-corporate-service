package ua.obs.corporate.web.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record UpdateClientDetailsRequest(@Min(1) long expectedRevision, @NotNull @Valid ClientDetailsRequest details) { }
