package ua.obs.corporate.support;

import jakarta.persistence.EntityManager;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional
public class TestDatabase {
    private final EntityManager entityManager;
    public TestDatabase(EntityManager entityManager) { this.entityManager = entityManager; }
    public void execute(String statement) { entityManager.createNativeQuery(statement).executeUpdate(); }
    @Transactional(readOnly=true)
    public <T> T scalar(String statement, Class<T> type) { return type.cast(entityManager.createNativeQuery(statement, type).getSingleResult()); }
    @SuppressWarnings("unchecked")
    @Transactional(readOnly=true)
    public <T> List<T> list(String statement, Class<T> type) { return entityManager.createNativeQuery(statement, type).getResultList(); }
}
