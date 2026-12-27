package ua.obs.corporate.wire;

import com.google.protobuf.InvalidProtocolBufferException;
import org.springframework.stereotype.Component;
import ua.obs.corporate.api.v1.CorporateClient;
import ua.obs.corporate.application.idempotency.ClientSnapshotCodec;
import ua.obs.corporate.domain.model.Client;

/** Receipts keep the CorporateClient protobuf encoding, so receipts recorded earlier stay replayable. */
@Component
public class ProtobufClientSnapshotCodec implements ClientSnapshotCodec {
    private final ClientWireMapper mapper;

    public ProtobufClientSnapshotCodec(ClientWireMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public byte[] encode(Client client) {
        return mapper.client(client).toByteArray();
    }

    @Override
    public Client decode(byte[] encoded) {
        try {
            return mapper.restore(CorporateClient.parseFrom(encoded));
        } catch (InvalidProtocolBufferException ex) {
            throw new IllegalStateException("Cannot process mutation receipt", ex);
        }
    }
}
