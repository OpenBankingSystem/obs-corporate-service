package ua.obs.corporate.infrastructure.persistence.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import ua.obs.corporate.infrastructure.persistence.entity.ClientEntity;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

public interface ClientJpaRepository extends JpaRepository<ClientEntity, UUID>, JpaSpecificationExecutor<ClientEntity> {
    @Lock(PESSIMISTIC_WRITE)
    @Query("select c from ClientEntity c where c.id = :id")
    Optional<ClientEntity> findLockedById(@Param("id") UUID id);

    Optional<ClientEntity> findByProviderCodeAndBankClientId(String providerCode, String bankClientId);
}
