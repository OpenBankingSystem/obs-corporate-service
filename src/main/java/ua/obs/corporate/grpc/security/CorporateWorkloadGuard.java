package ua.obs.corporate.grpc.security;

import io.grpc.*;

import java.net.URI;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.net.ssl.SSLSession;

import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.audit.AuditContext;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.wire.WorkloadPermissions;

@Component
@GlobalServerInterceptor
// Spring's observation interceptor (order 0) must wrap refusals as well as accepted calls.
@Order(100)
public class CorporateWorkloadGuard implements ServerInterceptor {
    public static final Context.Key<String> IDENTITY = Context.key("corporate-workload-identity");
    private static final String SERVICE = "obs.corporate.v1.CorporateClientService/";
    private final WorkloadPermissions permissions;
    private final AuditTrail audit;

    public CorporateWorkloadGuard(WorkloadPermissions permissions, AuditTrail audit) {
        this.permissions = permissions;
        this.audit = audit;
    }

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata metadata, ServerCallHandler<Q, A> next) {
        String peer = verifiedPeer(call);
        Status denial = peer == null ? Status.UNAUTHENTICATED : (!allowed(peer, call.getMethodDescriptor().getFullMethodName()) ? Status.PERMISSION_DENIED : null);
        if (denial != null) {
            ClientChange change = switch (call.getMethodDescriptor().getFullMethodName()) {
                case SERVICE + "RegisterClient" -> ClientChange.REGISTER;
                case SERVICE + "ReplaceClientDetails" -> ClientChange.REPLACE_DETAILS;
                case SERVICE + "ChangeClientState" -> ClientChange.CHANGE_STATE;
                default -> null;
            };
            if (change != null) try {
                audit.failure(peer == null ? AuditContext.anonymous("API") : AuditContext.workload(peer),
                        change.auditAction(), change.auditOperation(), null, null,
                        peer == null ? "AUTHENTICATION_REQUIRED" : "WORKLOAD_ACCESS_DENIED", true);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(CorporateWorkloadGuard.class)
                        .error("Corporate workload refusal audit unavailable: {}", failure.getClass().getSimpleName());
            }
            call.close(denial.withDescription("Workload access rejected"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }
        return Contexts.interceptCall(Context.current().withValue(IDENTITY, peer), call, metadata, next);
    }

    private boolean allowed(String peer, String method) {
        Set<String> callers = switch (method) {
            case SERVICE + "ReadClientForUser" -> permissions.delegatedReaders();
            case SERVICE + "RegisterClient", SERVICE + "ReplaceClientDetails", SERVICE + "ChangeClientState" ->
                    permissions.writers();
            case SERVICE + "ReadClient", SERVICE + "LocateBankClient", SERVICE + "BrowseClients" ->
                    permissions.readers();
            default -> Set.of();
        };
        return callers.contains(peer);
    }

    private String verifiedPeer(ServerCall<?, ?> call) {
        try {
            SSLSession tls = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
            if (tls == null) return null;
            Certificate[] certificates = tls.getPeerCertificates();
            if (certificates.length == 0 || !(certificates[0] instanceof X509Certificate certificate)) return null;
            certificate.checkValidity();
            if (certificate.getSubjectAlternativeNames() == null) return null;
            TreeSet<String> identities = new TreeSet<>();
            for (List<?> entry : certificate.getSubjectAlternativeNames()) {
                if (!Integer.valueOf(6).equals(entry.getFirst()) || !(entry.get(1) instanceof String value)) continue;
                URI uri = URI.create(value);
                if (value.length() <= 512 && "spiffe".equals(uri.getScheme()) && uri.getHost() != null
                        && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getQuery() == null && uri.getFragment() == null)
                    identities.add(value);
            }
            return identities.size() == 1 ? identities.first() : null;
        } catch (Exception ex) {
            return null;
        }
    }
}
