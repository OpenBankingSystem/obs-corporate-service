package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.util.UUID;

/** Image bytes only; media type, size and digest live on the client row so card reads never load the image. */
@Entity
@Table(name = "client_logos", schema = "corporate")
public class ClientLogoEntity {
    @Id
    @Column(name = "client_id", nullable = false)
    private UUID clientId;
    @Column(name = "content", nullable = false)
    private byte[] content;

    protected ClientLogoEntity() {
    }

    public ClientLogoEntity(UUID clientId, byte[] content) {
        this.clientId = clientId;
        this.content = content.clone();
    }

    public byte[] getContent() {
        return content.clone();
    }
}
