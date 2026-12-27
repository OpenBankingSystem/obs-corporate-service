package ua.obs.corporate.infrastructure.persistence.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ua.obs.corporate.infrastructure.persistence.entity.MutationKey;
import ua.obs.corporate.infrastructure.persistence.entity.MutationReceiptEntity;

public interface MutationReceiptJpaRepository extends JpaRepository<MutationReceiptEntity, MutationKey> {
    // Serialize retries across pods inside the same PostgreSQL transaction.
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:namespace, 321))", nativeQuery = true)
    Integer lockRequest(@Param("namespace") String namespace);

    @Query(value = """
            SELECT * FROM corporate.mutation_receipts
            WHERE response_version = 1 OR response_key_id <> :active OR response_algorithm <> :algorithm
            ORDER BY recorded_at, caller, operation, request_key
            LIMIT 100 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<MutationReceiptEntity> forRekey(@Param("active") String active, @Param("algorithm") String algorithm);
}
