package ua.obs.corporate.infrastructure.persistence.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.corporate.infrastructure.persistence.entity.RegistryAuditEntity;

public interface RegistryAuditJpaRepository extends JpaRepository<RegistryAuditEntity, UUID> { }
