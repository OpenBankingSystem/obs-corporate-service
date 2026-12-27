package ua.obs.corporate.grpc;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;

import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.audit.AuditContext;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.audit.CorporateAuditScope;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.grpc.security.CorporateWorkloadGuard;

/** Completes gRPC calls: verified workload caller, mutation audit scope and status with ErrorInfo for every refusal. */
@Component
public class GrpcCalls {
    private final AuditTrail audit;

    public GrpcCalls(AuditTrail audit) {
        this.audit = audit;
    }

    public String caller() {
        String caller = CorporateWorkloadGuard.IDENTITY.get();
        if (caller == null) throw Status.UNAUTHENTICATED.asRuntimeException();
        return caller;
    }

    public <T> void mutate(StreamObserver<T> observer, ClientChange change, String resourceId, Supplier<T> action) {
        respond(observer, () -> {
            AuditContext context = AuditContext.workload(caller());
            try (CorporateAuditScope scope = CorporateAuditScope.open(context)) {
                try { return action.get(); }
                catch (RuntimeException failure) {
                    CorporateAuditScope.recordFailure(audit, context, change.auditAction(), change.auditOperation(), resourceId, failure);
                    throw failure;
                }
            }
        });
    }

    public <T> void respond(StreamObserver<T> observer, Supplier<T> action) {
        T response;
        try {
            response = action.get();
        } catch (RequestFailure p) {
            Status status = switch (p.kind()) {
                case UNAUTHENTICATED -> Status.UNAUTHENTICATED;
                case DENIED -> Status.PERMISSION_DENIED;
                case INVALID -> Status.INVALID_ARGUMENT;
                case UNAVAILABLE -> Status.UNAVAILABLE;
            };
            observer.onError(error(status, p.code()));
            return;
        } catch (RegistryProblem p) {
            Status status = switch (p.reason()) {
                case INVALID_REQUEST -> Status.INVALID_ARGUMENT;
                case NOT_FOUND -> Status.NOT_FOUND;
                case ALREADY_REGISTERED -> Status.ALREADY_EXISTS;
                case STALE_REVISION -> Status.ABORTED;
                case INVALID_TRANSITION, IDEMPOTENCY_CONFLICT, NOT_ACTIVE -> Status.FAILED_PRECONDITION;
            };
            observer.onError(error(status, p.reason().name()));
            return;
        } catch (DataAccessException ex) {
            observer.onError(error(Status.UNAVAILABLE, "REGISTRY_UNAVAILABLE"));
            return;
        } catch (StatusRuntimeException ex) {
            observer.onError(ex);
            return;
        } catch (RuntimeException ex) {
            observer.onError(error(Status.INTERNAL, "REGISTRY_FAILURE"));
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }

    private StatusRuntimeException error(Status status, String reason) {
        return StatusProto.toStatusRuntimeException(com.google.rpc.Status.newBuilder().setCode(status.getCode().value())
                .setMessage("Corporate request could not be completed")
                .addDetails(Any.pack(ErrorInfo.newBuilder().setDomain("obs.corporate.v1").setReason(reason).build())).build());
    }
}
