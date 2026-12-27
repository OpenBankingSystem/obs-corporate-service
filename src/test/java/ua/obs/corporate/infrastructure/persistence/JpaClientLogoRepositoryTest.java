package ua.obs.corporate.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.ClientLogoImage;
import ua.obs.corporate.infrastructure.persistence.entity.ClientEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientLogoEntity;
import ua.obs.corporate.infrastructure.persistence.repository.ClientJpaRepository;
import ua.obs.corporate.infrastructure.persistence.repository.ClientLogoJpaRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JpaClientLogoRepositoryTest {
    private static final UUID CLIENT_ID = UUID.fromString("01960000-0000-7000-8000-000000000001");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    @Mock
    private ClientJpaRepository clients;
    @Mock
    private ClientLogoJpaRepository logos;

    @Test
    void aggregateWithoutLogoMetadataHidesAnyStoredBytes() {
        ClientEntity client = mock(ClientEntity.class);
        when(clients.findById(CLIENT_ID)).thenReturn(Optional.of(client));

        assertThat(repository().findLogo(CLIENT_ID)).isEmpty();
        verifyNoInteractions(logos);
    }

    @Test
    void missingAggregateCannotExposeOrphanedLogoBytes() {
        when(clients.findById(CLIENT_ID)).thenReturn(Optional.empty());

        assertThat(repository().findLogo(CLIENT_ID)).isEmpty();
        verifyNoInteractions(logos);
    }

    @Test
    void reconstructsImageUsingAggregateMetadataAndStoredBytes() {
        ClientEntity client = mock(ClientEntity.class);
        when(client.getLogoMediaType()).thenReturn("image/png");
        when(clients.findById(CLIENT_ID)).thenReturn(Optional.of(client));
        when(logos.findById(CLIENT_ID)).thenReturn(Optional.of(new ClientLogoEntity(CLIENT_ID, PNG)));

        assertThat(repository().findLogo(CLIENT_ID)).contains(ClientLogoImage.of("image/png", PNG));
    }

    @Test
    void missingImageBytesReturnNoLogo() {
        ClientEntity client = mock(ClientEntity.class);
        when(client.getLogoMediaType()).thenReturn("image/png");
        when(clients.findById(CLIENT_ID)).thenReturn(Optional.of(client));
        when(logos.findById(CLIENT_ID)).thenReturn(Optional.empty());

        assertThat(repository().findLogo(CLIENT_ID)).isEmpty();
    }

    @Test
    void logoConstraintFailureIsReportedInsideTheWriteCall() {
        when(logos.saveAndFlush(any(ClientLogoEntity.class)))
                .thenThrow(new DataIntegrityViolationException("client foreign key"));

        assertThatThrownBy(() -> repository().storeLogo(CLIENT_ID, ClientLogoImage.of("image/png", PNG)))
                .isInstanceOfSatisfying(RegistryProblem.class,
                        problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST));
    }

    private JpaClientLogoRepository repository() {
        return new JpaClientLogoRepository(clients, logos);
    }
}
