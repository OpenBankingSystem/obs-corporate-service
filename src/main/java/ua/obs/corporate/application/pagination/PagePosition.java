package ua.obs.corporate.application.pagination;

import java.time.Instant;
import java.util.UUID;

public record PagePosition(Instant createdAt, UUID id) {
    }
