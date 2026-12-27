package ua.obs.corporate.audit;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.journal.AuditedClientMutation;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CorporateAuditBoundaryTest {
    private static final String CALLER = "spiffe://obs.test/writer";
    private static final UUID CLIENT_ID = UUID.fromString("019d0100-0000-7000-8000-000000000001");
    private final AuditTrail audit = mock(AuditTrail.class);
    private final CorporateAuditBoundary boundary = new CorporateAuditBoundary(audit);

    @Test
    void anArbitraryMethodUsesTheDeclaredChangeAndPreservesItsFailure() {
        RegistryProblem failure = new RegistryProblem(RegistryProblem.Reason.STALE_REVISION);
        ArbitraryMutation target = proxy(new ArbitraryMutation(failure));

        assertThatThrownBy(() -> target.uploadBranding(CALLER, "key", new byte[]{1}, CLIENT_ID)).isSameAs(failure);

        verify(audit).failure(AuditContext.trustedCaller(CALLER), "CLIENT_LOGO_REPLACED", "UPDATE", "CLIENT",
                CLIENT_ID.toString(), "STALE_REVISION", true);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void nestedMutationsReuseVerifiedIdentityAndRecordOneFailure() {
        RegistryProblem failure = new RegistryProblem(RegistryProblem.Reason.STALE_REVISION);
        ArbitraryMutation nested = proxy(new ArbitraryMutation(failure));
        IdentityMutation target = proxy(new IdentityMutation(nested));
        AccessIdentity identity = new AccessIdentity(Realm.BANK,
                UUID.fromString("019d0100-0000-7000-8000-000000000002"),
                UUID.fromString("019d0100-0000-7000-8000-000000000003"), null, null);

        assertThatThrownBy(() -> target.editBranding(identity, "key", new byte[]{1}, CLIENT_ID)).isSameAs(failure);

        verify(audit).failure(CorporateAuditScope.identity(identity), "CLIENT_LOGO_REPLACED", "UPDATE", "CLIENT",
                CLIENT_ID.toString(), "STALE_REVISION", true);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void methodsWithoutTheMutationAnnotationDoNotEmitFailureAudit() {
        RegistryProblem failure = new RegistryProblem(RegistryProblem.Reason.NOT_FOUND);
        ArbitraryMutation target = proxy(new ArbitraryMutation(failure));

        assertThatThrownBy(target::read).isSameAs(failure);

        verifyNoInteractions(audit);
    }

    @Test
    void auditUnavailabilityKeepsTheOriginalMutationFailure() {
        RegistryProblem failure = new RegistryProblem(RegistryProblem.Reason.STALE_REVISION);
        RuntimeException unavailable = new IllegalStateException("audit unavailable");
        doThrow(unavailable).when(audit).failure(any(), any(), any(), any(), any(), any(), anyBoolean());
        ArbitraryMutation target = proxy(new ArbitraryMutation(failure));

        assertThatThrownBy(() -> target.uploadBranding(CALLER, "key", new byte[]{1}, CLIENT_ID))
                .isSameAs(failure).hasSuppressedException(unavailable);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(boundary);
        return (T) factory.getProxy();
    }

    public static class ArbitraryMutation {
        private final RegistryProblem failure;

        public ArbitraryMutation(RegistryProblem failure) {
            this.failure = failure;
        }

        @AuditedClientMutation(ClientChange.REPLACE_LOGO)
        public void uploadBranding(String caller, String key, byte[] payload, UUID clientId) {
            throw failure;
        }

        public void read() {
            throw failure;
        }
    }

    public static class IdentityMutation {
        private final ArbitraryMutation nested;

        public IdentityMutation(ArbitraryMutation nested) {
            this.nested = nested;
        }

        @AuditedClientMutation(ClientChange.REPLACE_LOGO)
        public void editBranding(AccessIdentity identity, String key, byte[] payload, UUID clientId) {
            nested.uploadBranding(identity.auditCaller(), key, payload, clientId);
        }
    }
}
