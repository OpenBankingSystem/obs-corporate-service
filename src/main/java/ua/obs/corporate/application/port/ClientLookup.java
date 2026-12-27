package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;

/** Required client reads; absence is reported as NOT_FOUND. */
public interface ClientLookup {
    Client read(UUID id);
}
