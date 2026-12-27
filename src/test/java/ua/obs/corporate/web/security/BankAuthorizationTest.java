package ua.obs.corporate.web.security;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.BankPermission;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.exception.RequestFailure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BankAuthorizationTest {
    private static final UUID USER = UUID.fromString("019d0100-0000-7000-8000-000000000002");
    private static final UUID SESSION = UUID.fromString("019d0100-0000-7000-8000-000000000003");
    private final PermissionAccess permissions = mock(PermissionAccess.class);
    private final BankAuthorization authorization = new BankAuthorization(permissions);

    @Test
    void authorizesAdministratorUsingOnlyRegistryPermissionDecision() {
        AccessIdentity identity = new AccessIdentity(Realm.BANK, USER, SESSION, null, null);
        UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of());

        assertThat(authorization.isAdmin(authentication)).isTrue();
        verify(permissions).require(identity, null, BankPermission.ADMIN);
    }

    @Test
    void clientAndUnauthenticatedPrincipalsCannotAcquireBankPermission() {
        AccessIdentity client = new AccessIdentity(Realm.CLIENT, USER, SESSION, USER, USER);
        AccessIdentity bank = new AccessIdentity(Realm.BANK, USER, SESSION, null, null);

        assertThat(authorization.isAdmin(null)).isFalse();
        assertThat(authorization.isAdmin(UsernamePasswordAuthenticationToken.authenticated(client, null, List.of()))).isFalse();
        assertThat(authorization.isAdmin(UsernamePasswordAuthenticationToken.unauthenticated(bank, null))).isFalse();
        assertThat(authorization.isAdmin(UsernamePasswordAuthenticationToken.authenticated("admin", null, List.of()))).isFalse();
        verifyNoInteractions(permissions);
    }

    @Test
    void policyRefusalsAndUnavailablePolicyServiceFailClosed() {
        AccessIdentity identity = new AccessIdentity(Realm.BANK, USER, SESSION, null, null);
        UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of());
        RequestFailure denial = RequestFailure.denied("ACCESS_DENIED");
        RequestFailure unavailable = RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        doThrow(denial, unavailable).when(permissions).require(identity, null, BankPermission.ADMIN);

        assertThatThrownBy(() -> authorization.isAdmin(authentication)).isSameAs(denial);
        assertThatThrownBy(() -> authorization.isAdmin(authentication)).isSameAs(unavailable);
    }
}
