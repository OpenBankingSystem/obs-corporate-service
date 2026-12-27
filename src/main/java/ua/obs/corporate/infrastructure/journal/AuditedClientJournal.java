package ua.obs.corporate.infrastructure.journal;

import java.time.Instant;

import org.springframework.stereotype.Component;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.application.journal.ClientJournal;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.audit.CorporateAuditScope;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.infrastructure.persistence.entity.RegistryAuditEntity;
import ua.obs.corporate.infrastructure.persistence.repository.RegistryAuditJpaRepository;

/** Local registry history plus the central audit event, both appended in the caller's registry transaction. */
@Component
public class AuditedClientJournal implements ClientJournal {
    private final RegistryAuditJpaRepository history;
    private final AuditTrail audit;

    public AuditedClientJournal(RegistryAuditJpaRepository history, AuditTrail audit) {
        this.history = history;
        this.audit = audit;
    }

    @Override
    public void changed(String caller, ClientChange change, Client client, Instant at) {
        history.saveAndFlush(new RegistryAuditEntity(client.id(), caller, change.name(), client.revision(), at));
        audit.success(CorporateAuditScope.context(caller).withClient(client.id()), change.auditAction(), change.auditOperation(),
                "CLIENT", client.id().toString(), client.revision());
    }
}
