package ua.obs.corporate.application.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.ClientMembership;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.port.ClientLookup;
import ua.obs.corporate.application.port.ClientLogoUpdates;
import ua.obs.corporate.application.port.ClientPresentationUpdates;
import ua.obs.corporate.infrastructure.serialization.JacksonMutationFingerprintCodec;
import ua.obs.corporate.application.access.ClientPermission;
import ua.obs.corporate.application.access.PermissionGrant;
import ua.obs.corporate.application.command.RemoveClientLogo;
import ua.obs.corporate.application.command.ReplaceClientPresentation;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.application.idempotency.IdempotentRequests;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientSelfServiceTest {
    static final UUID COMPANY = UUID.fromString("019d0100-0000-7000-8000-000000000001");
    static final AccessIdentity USER = new AccessIdentity(AccessAuthentication.Realm.CLIENT, UUID.fromString("019d0100-0000-7000-8000-000000000002"),
            UUID.fromString("019d0100-0000-7000-8000-000000000003"), UUID.fromString("019d0100-0000-7000-8000-000000000004"), COMPANY);
    final ClientLookup clients = mock(ClientLookup.class);
    final ClientLogoUpdates logos = mock(ClientLogoUpdates.class);
    final ClientPresentationUpdates presentations = mock(ClientPresentationUpdates.class);
    final ClientMembership membership = mock(ClientMembership.class);
    final PermissionAccess access = mock(PermissionAccess.class);
    final ClientSelfService service = new ClientSelfService(clients, logos, presentations, membership, access,
            new IdempotentRequests(new JacksonMutationFingerprintCodec(JsonMapper.builder().build())));

    @Test
    void permissionTableCoversTheWholeCatalogueWithFreshDecisions() {
        when(access.allows(USER, COMPANY, ClientPermission.DETAILS_READ)).thenReturn(true);
        when(access.allows(USER, COMPANY, ClientPermission.WEBSITE_UPDATE)).thenReturn(true);
        List<PermissionGrant> table = service.permissions(USER);
        assertThat(table).extracting(PermissionGrant::permission).containsExactly(ClientPermission.values());
        assertThat(table).filteredOn(PermissionGrant::granted).extracting(PermissionGrant::permission)
                .containsExactly(ClientPermission.DETAILS_READ, ClientPermission.WEBSITE_UPDATE);
        verify(membership).requireMembership(USER, COMPANY);
    }

    @Test
    void onlyChangedFieldsNeedTheirPermission() {
        when(clients.read(COMPANY)).thenReturn(card("+380441234567", new ClientPresentation(null, "Опис")));
        ReplaceClientPresentation command = new ReplaceClientPresentation(4, "+380441234567", "https://example.test", "Опис");
        service.replacePresentation(USER, "site", command);
        verify(membership).requireMembership(USER, COMPANY);
        verify(access).require(USER, COMPANY, ClientPermission.DETAILS_READ);
        verify(access).require(USER, COMPANY, ClientPermission.WEBSITE_UPDATE);
        verify(access, never()).require(USER, COMPANY, ClientPermission.PHONE_UPDATE);
        verify(access, never()).require(USER, COMPANY, ClientPermission.DESCRIPTION_UPDATE);
        verify(presentations).replacePresentation(eq("http:client:" + USER.userId()), eq("site"), any(), eq(COMPANY), eq(4L),
                eq("+380441234567"), eq(new ClientPresentation("https://example.test", "Опис")));
    }

    @Test
    void aMissingFieldPermissionStopsTheWholeChange() {
        when(clients.read(COMPANY)).thenReturn(card(null, ClientPresentation.NONE));
        doThrow(RequestFailure.denied("ACCESS_DENIED")).when(access).require(USER, COMPANY, ClientPermission.PHONE_UPDATE);
        assertThatThrownBy(() -> service.replacePresentation(USER, "phone",
                new ReplaceClientPresentation(4, "+380441234567", "https://example.test", null))).isInstanceOf(RequestFailure.class);
        verify(presentations, never()).replacePresentation(any(), any(), any(), any(), anyLong(), any(), any());
    }

    @Test
    void invalidValuesAndForeignRealmsAreRefusedBeforeReadingTheCard() {
        assertThatThrownBy(() -> service.replacePresentation(USER, "bad", new ReplaceClientPresentation(4, null, "javascript:alert(1)", null)))
                .isInstanceOf(RegistryProblem.class);
        assertThatThrownBy(() -> service.replacePresentation(USER, " padded ", new ReplaceClientPresentation(4, null, null, null)))
                .isInstanceOf(RequestFailure.class);
        AccessIdentity bank = new AccessIdentity(AccessAuthentication.Realm.BANK, USER.userId(), USER.sessionId(), null, null);
        assertThatThrownBy(() -> service.permissions(bank)).isInstanceOf(RequestFailure.class);
        assertThatThrownBy(() -> service.removeLogo(bank, "logo", new RemoveClientLogo(4))).isInstanceOf(RequestFailure.class);
        verifyNoInteractions(clients, logos, presentations);
    }

    @Test
    void logoChangesNeedTheLogoPermission() {
        doThrow(RequestFailure.denied("ACCESS_DENIED")).when(access).require(USER, COMPANY, ClientPermission.LOGO_UPDATE);
        assertThatThrownBy(() -> service.removeLogo(USER, "logo", new RemoveClientLogo(4))).isInstanceOf(RequestFailure.class);
        verify(logos, never()).removeLogo(any(), any(), any(), any(), anyLong());
    }

    private static Client card(String phone, ClientPresentation presentation) {
        ClientDetails details = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ Приклад", null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001"), new ClientBankReference("bank", "1"),
                true, null, null, phone, null, null, null, null, null, List.of());
        Instant at = Instant.parse("2026-01-02T03:04:05Z");
        return new Client(COMPANY, details, ClientState.ACTIVE, 4, at, at, null, null, presentation);
    }
}
