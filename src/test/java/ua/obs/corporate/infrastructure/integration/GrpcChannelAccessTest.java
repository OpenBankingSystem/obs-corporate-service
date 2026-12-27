package ua.obs.corporate.infrastructure.integration;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.BankPermission;
import ua.obs.corporate.application.access.ClientMembership;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.exception.RequestFailure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class GrpcChannelAccessTest {
    private final ExternalCalls calls = mock(ExternalCalls.class);
    private final GrpcChannelAccess provider = new GrpcChannelAccess(
            new HttpDependencyProperties(null, null, null, null, null, null, null), calls,
            mock(io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor.class));

    @Test
    void authenticationStillRejectsMalformedTokensBeforeCallingDependencies() {
        AccessAuthentication authentication = provider;
        String[] malformed = {null, "", " ", "token token", "token\t", "token\n", "a".repeat(8193)};

        for (String token : malformed) {
            assertThatThrownBy(() -> authentication.authenticate(Realm.CLIENT, token))
                    .isInstanceOfSatisfying(RequestFailure.class, failure -> {
                        assertThat(failure.kind()).isEqualTo(RequestFailure.Kind.UNAUTHENTICATED);
                        assertThat(failure.code()).isEqualTo("INVALID_ACCESS_TOKEN");
                    });
        }
        verifyNoInteractions(calls);
    }

    @Test
    void focusedPortsRetainUnavailableDependencyRefusals() {
        AccessAuthentication authentication = provider;
        ClientMembership membership = provider;
        PermissionAccess permissions = provider;
        UUID user = UUID.fromString("019d0100-0000-7000-8000-000000000001");
        AccessIdentity client = new AccessIdentity(Realm.CLIENT, user, user, user, user);
        AccessIdentity bank = new AccessIdentity(Realm.BANK, user, user, null, null);

        assertUnavailable(() -> authentication.authenticate(Realm.CLIENT, "valid-token"));
        assertUnavailable(() -> authentication.authenticate(Realm.BANK, "valid-token"));
        assertUnavailable(() -> membership.requireMembership(client, user));
        assertUnavailable(() -> permissions.require(bank, null, BankPermission.ADMIN));
        verifyNoInteractions(calls);
    }

    private static void assertUnavailable(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(RequestFailure.class, failure -> {
            assertThat(failure.kind()).isEqualTo(RequestFailure.Kind.UNAVAILABLE);
            assertThat(failure.code()).isEqualTo("ACCESS_SERVICE_UNAVAILABLE");
        });
    }
}
