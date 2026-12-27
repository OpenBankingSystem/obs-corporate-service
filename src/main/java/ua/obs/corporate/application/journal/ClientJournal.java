package ua.obs.corporate.application.journal;

import java.time.Instant;

import ua.obs.corporate.domain.model.Client;

/** Records a change inside the registry transaction, so the history and the audit event roll back with it. */
public interface ClientJournal {
    void changed(String caller, ClientChange change, Client client, Instant at);
}
