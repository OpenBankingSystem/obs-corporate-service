package ua.obs.corporate.infrastructure.persistence;

import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.*;

/** Translates flushed constraint and version failures into registry outcomes at the repository boundary. */
public final class PersistenceFailures {
    private PersistenceFailures() { }

    public static <T> T translate(Supplier<T> write) {
        try {
            return write.get();
        } catch (DuplicateKeyException ex) {
            throw new RegistryProblem(ALREADY_REGISTERED);
        } catch (DataIntegrityViolationException ex) {
            throw new RegistryProblem(duplicate(ex) ? ALREADY_REGISTERED : INVALID_REQUEST);
        } catch (OptimisticLockingFailureException ex) {
            throw new RegistryProblem(STALE_REVISION);
        }
    }

    static boolean duplicate(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException constraint
                    && "23505".equals(constraint.getSQLState())) return true;
        }
        return false;
    }
}
