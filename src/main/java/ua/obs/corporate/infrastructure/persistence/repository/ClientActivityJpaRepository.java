package ua.obs.corporate.infrastructure.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.corporate.infrastructure.persistence.entity.ClientActivityEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientActivityId;

public interface ClientActivityJpaRepository extends JpaRepository<ClientActivityEntity, ClientActivityId> {
    List<ClientActivityEntity> findByClientIdIn(Collection<UUID> ids);

    void deleteByClientId(UUID id);
}
