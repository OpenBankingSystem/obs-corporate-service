package ua.obs.corporate.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.corporate.application.idempotency.ClientMutations;
import ua.obs.corporate.application.journal.AuditedClientMutation;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.application.journal.ClientJournal;
import ua.obs.corporate.application.port.ClientPresentationUpdates;
import ua.obs.corporate.application.port.ClientRegistration;
import ua.obs.corporate.application.port.ManagedClientChanges;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.*;
import ua.obs.corporate.domain.repository.ClientLocking;
import ua.obs.corporate.domain.repository.ClientLogoWriter;
import ua.obs.corporate.domain.repository.ClientReader;
import ua.obs.corporate.domain.repository.ClientWriter;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.NOT_FOUND;

/** Atomic aggregate changes; receipt and journal writes participate in the same transaction. */
@Service
public class RegistryCommands implements ClientRegistration, ManagedClientChanges, ClientPresentationUpdates {
    private final ClientReader clients;
    private final ClientLocking locking;
    private final ClientWriter writes;
    private final ClientLogoWriter logos;
    private final ClientMutations mutations;
    private final ClientJournal journal;
    private final Clock clock;

    public RegistryCommands(ClientReader clients, ClientLocking locking, ClientWriter writes, ClientLogoWriter logos,
            ClientMutations mutations, ClientJournal journal, Clock clock) {
        this.clients = clients;
        this.locking = locking;
        this.writes = writes;
        this.logos = logos;
        this.mutations = mutations;
        this.journal = journal;
        this.clock = clock;
    }

    @Override
    @AuditedClientMutation(ClientChange.REGISTER)
    @Transactional
    public Client register(String caller, String key, byte[] payload, ClientDetails details) {
        return mutations.execute(caller, ClientChange.REGISTER, key, payload, () -> {
            UUID id = writes.add(Client.register(details, timestamp()));
            return recorded(caller, ClientChange.REGISTER, id);
        });
    }

    @Override
    @AuditedClientMutation(ClientChange.REPLACE_DETAILS)
    @Transactional
    public Client replace(String caller, String key, byte[] payload, UUID id, long expected, ClientDetails details) {
        return mutations.execute(caller, ClientChange.REPLACE_DETAILS, key, payload, () -> {
            Client current = lockedClient(id, expected);
            writes.update(current.replaceDetails(details, timestamp()));
            return recorded(caller, ClientChange.REPLACE_DETAILS, id);
        });
    }

    @Override
    @AuditedClientMutation(ClientChange.CHANGE_STATE)
    @Transactional
    public Client changeState(String caller, String key, byte[] payload, UUID id, long expected, ClientState state) {
        return mutations.execute(caller, ClientChange.CHANGE_STATE, key, payload, () -> {
            Client current = lockedClient(id, expected);
            Client changed = current.changeState(state, timestamp());
            if (changed == current) return current;
            writes.update(changed);
            return recorded(caller, ClientChange.CHANGE_STATE, id);
        });
    }

    @Override
    @AuditedClientMutation(ClientChange.REPLACE_LOGO)
    @Transactional
    public Client replaceLogo(String caller, String key, byte[] payload, UUID id, long expected, ClientLogoImage image) {
        return mutations.execute(caller, ClientChange.REPLACE_LOGO, key, payload, () -> {
            Client current = lockedClient(id, expected);
            writes.update(current.replaceLogo(image.metadata(), timestamp()));
            logos.storeLogo(id, image);
            return recorded(caller, ClientChange.REPLACE_LOGO, id);
        });
    }

    @Override
    @AuditedClientMutation(ClientChange.REMOVE_LOGO)
    @Transactional
    public Client removeLogo(String caller, String key, byte[] payload, UUID id, long expected) {
        return mutations.execute(caller, ClientChange.REMOVE_LOGO, key, payload, () -> {
            Client current = lockedClient(id, expected);
            Client changed = current.removeLogo(timestamp());
            if (changed == current) return current;
            writes.update(changed);
            logos.deleteLogo(id);
            return recorded(caller, ClientChange.REMOVE_LOGO, id);
        });
    }

    @Override
    @AuditedClientMutation(ClientChange.REPLACE_PRESENTATION)
    @Transactional
    public Client replacePresentation(String caller, String key, byte[] payload, UUID id, long expected, String phone,
            ClientPresentation presentation) {
        return mutations.execute(caller, ClientChange.REPLACE_PRESENTATION, key, payload, () -> {
            Client current = lockedClient(id, expected);
            Client changed = current.replacePresentation(phone, presentation, timestamp());
            if (changed == current) return current;
            writes.update(changed);
            return recorded(caller, ClientChange.REPLACE_PRESENTATION, id);
        });
    }

    private Client lockedClient(UUID id, long expected) {
        Client current = locking.findForUpdate(id).orElseThrow(() -> new RegistryProblem(NOT_FOUND));
        current.requireRevision(expected);
        return current;
    }

    private Client recorded(String caller, ClientChange change, UUID id) {
        Client stored = clients.find(id).orElseThrow(() -> new RegistryProblem(NOT_FOUND));
        journal.changed(caller, change, stored, timestamp());
        return stored;
    }

    private Instant timestamp() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

}
