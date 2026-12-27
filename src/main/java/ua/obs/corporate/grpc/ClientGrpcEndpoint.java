package ua.obs.corporate.grpc;

import io.grpc.stub.StreamObserver;

import org.springframework.stereotype.Service;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.application.port.UserClientQueries;
import ua.obs.corporate.application.port.ClientRegistryQueries;
import ua.obs.corporate.application.port.ClientRegistration;
import ua.obs.corporate.application.port.ClientDetailsUpdates;
import ua.obs.corporate.application.port.ClientStateChanges;
import ua.obs.corporate.wire.ClientWireMapper;

@Service
public class ClientGrpcEndpoint extends CorporateClientServiceGrpc.CorporateClientServiceImplBase {
    private final ClientRegistryQueries queries;
    private final ClientRegistration registration;
    private final ClientDetailsUpdates details;
    private final ClientStateChanges states;
    private final UserClientQueries userQueries;
    private final ClientWireMapper mapper;
    private final GrpcCalls calls;

    public ClientGrpcEndpoint(ClientRegistryQueries queries, ClientRegistration registration, ClientDetailsUpdates details,
            ClientStateChanges states, UserClientQueries userQueries, ClientWireMapper mapper, GrpcCalls calls) {
        this.queries = queries;
        this.registration = registration;
        this.details = details;
        this.states = states;
        this.userQueries = userQueries;
        this.mapper = mapper;
        this.calls = calls;
    }

    @Override
    public void readClientForUser(ReadClientForUserRequest r, StreamObserver<CorporateClient> o) {
        calls.respond(o, () -> mapper.client(userQueries.forUser(r.getAccessToken(), mapper.clientId(r.getClientId()))));
    }

    @Override
    public void registerClient(RegisterClientRequest r, StreamObserver<CorporateClient> o) {
        calls.mutate(o, ClientChange.REGISTER, null, () -> mapper.client(registration.register(calls.caller(),
                mapper.idempotencyKey(r.getIdempotencyKey()), r.toByteArray(), mapper.registration(r))));
    }

    @Override
    public void readClient(ReadClientRequest r, StreamObserver<CorporateClient> o) {
        calls.respond(o, () -> mapper.client(queries.read(mapper.clientId(r.getClientId()))));
    }

    @Override
    public void locateBankClient(LocateBankClientRequest r, StreamObserver<CorporateClient> o) {
        calls.respond(o, () -> mapper.client(queries.locate(mapper.bankReference(r))));
    }

    @Override
    public void replaceClientDetails(ReplaceClientDetailsRequest r, StreamObserver<CorporateClient> o) {
        calls.mutate(o, ClientChange.REPLACE_DETAILS, mapper.auditClientId(r.getClientId()), () -> mapper.client(details.replace(calls.caller(),
                mapper.idempotencyKey(r.getIdempotencyKey()), r.toByteArray(), mapper.clientId(r.getClientId()), r.getExpectedRevision(),
                mapper.replacement(r))));
    }

    @Override
    public void changeClientState(ChangeClientStateRequest r, StreamObserver<CorporateClient> o) {
        calls.mutate(o, ClientChange.CHANGE_STATE, mapper.auditClientId(r.getClientId()), () -> mapper.client(states.changeState(calls.caller(),
                mapper.idempotencyKey(r.getIdempotencyKey()), r.toByteArray(), mapper.clientId(r.getClientId()), r.getExpectedRevision(),
                mapper.state(r.getState()))));
    }

    @Override
    public void browseClients(BrowseClientsRequest r, StreamObserver<BrowseClientsResponse> o) {
        calls.respond(o, () -> mapper.page(queries.browse(calls.caller(), r.getPageSize(), r.getPageToken(),
                mapper.kindFilter(r.getKind()), mapper.stateFilter(r.getState()))));
    }
}
