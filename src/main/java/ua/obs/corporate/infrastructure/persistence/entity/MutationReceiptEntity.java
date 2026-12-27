package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.Instant;
import ua.obs.corporate.infrastructure.security.ReceiptCipher.Identity;
import ua.obs.corporate.infrastructure.security.ReceiptCipher.Snapshot;

@Entity
@Table(name = "mutation_receipts", schema = "corporate")
public class MutationReceiptEntity {
    @EmbeddedId
    private MutationKey id;
    @Column(nullable = false)
    private byte[] fingerprint;
    @Column(nullable = false)
    private byte[] response;
    @Column(name = "response_version", nullable = false)
    private short responseVersion;
    @Column(name = "response_algorithm", length = 32)
    private String responseAlgorithm;
    @Column(name = "response_key_id", length = 24)
    private String responseKeyId;
    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected MutationReceiptEntity() {
    }

    public MutationReceiptEntity(MutationKey id, byte[] fingerprint, Snapshot snapshot, Instant recordedAt) {
        this.id = id;
        this.fingerprint = fingerprint.clone();
        replace(snapshot);
        this.recordedAt = recordedAt;
    }

    public byte[] getFingerprint() {
        return fingerprint.clone();
    }

    public Identity identity() {
        return new Identity(id.getCaller(), id.getOperation(), id.getRequestKey(), getFingerprint());
    }

    public Snapshot snapshot() {
        return new Snapshot(responseVersion, responseAlgorithm, responseKeyId, response.clone());
    }

    public void replace(Snapshot snapshot) {
        responseVersion = snapshot.version();
        responseAlgorithm = snapshot.algorithm();
        responseKeyId = snapshot.keyId();
        response = snapshot.response().clone();
    }
}
