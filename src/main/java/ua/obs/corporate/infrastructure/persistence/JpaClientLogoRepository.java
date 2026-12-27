package ua.obs.corporate.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;
import ua.obs.corporate.domain.model.ClientLogoImage;
import ua.obs.corporate.domain.repository.ClientLogoReader;
import ua.obs.corporate.domain.repository.ClientLogoWriter;
import ua.obs.corporate.infrastructure.persistence.entity.ClientEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientLogoEntity;
import ua.obs.corporate.infrastructure.persistence.repository.ClientJpaRepository;
import ua.obs.corporate.infrastructure.persistence.repository.ClientLogoJpaRepository;

/** Persists logo image bytes separately from aggregate hydration and relation updates. */
@Repository
public class JpaClientLogoRepository implements ClientLogoReader, ClientLogoWriter {
    private final ClientJpaRepository clients;
    private final ClientLogoJpaRepository logos;

    public JpaClientLogoRepository(ClientJpaRepository clients, ClientLogoJpaRepository logos) {
        this.clients = clients;
        this.logos = logos;
    }

    @Override
    public Optional<ClientLogoImage> findLogo(UUID id) {
        Optional<ClientEntity> client = clients.findById(id);
        if (client.isEmpty() || client.get().getLogoMediaType() == null) return Optional.empty();
        String mediaType = client.get().getLogoMediaType();
        return logos.findById(id).map(logo -> ClientLogoImage.of(mediaType, logo.getContent()));
    }

    @Override
    public void storeLogo(UUID id, ClientLogoImage image) {
        PersistenceFailures.translate(() -> logos.saveAndFlush(new ClientLogoEntity(id, image.content())));
    }

    @Override
    public void deleteLogo(UUID id) {
        logos.deleteById(id);
        logos.flush();
    }
}
