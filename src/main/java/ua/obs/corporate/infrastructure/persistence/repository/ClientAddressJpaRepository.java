package ua.obs.corporate.infrastructure.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.corporate.infrastructure.persistence.entity.ClientAddressEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientAddressId;

public interface ClientAddressJpaRepository extends JpaRepository<ClientAddressEntity, ClientAddressId> {
    List<ClientAddressEntity> findByClientIdIn(Collection<UUID> ids);

    void deleteByClientId(UUID id);
}
