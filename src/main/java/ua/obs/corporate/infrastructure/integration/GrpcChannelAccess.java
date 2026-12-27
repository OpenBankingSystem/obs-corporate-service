package ua.obs.corporate.infrastructure.integration;

import ua.obs.corporate.application.access.AccessIdentity;
import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import io.netty.handler.ssl.SslContext;
import jakarta.annotation.PreDestroy;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;

import java.io.File;
import java.util.*;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.access.ClientMembership;
import ua.obs.corporate.application.access.Permission;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.infrastructure.integration.authwire.*;

@Component
public final class GrpcChannelAccess implements AccessAuthentication, ClientMembership, PermissionAccess {
    private final ExternalCalls calls;
    private final ObservationGrpcClientInterceptor observation;
    private final Map<Realm, ManagedChannel> auth = new EnumMap<>(Realm.class);
    private final Map<Realm, ManagedChannel> permissions = new EnumMap<>(Realm.class);

    public GrpcChannelAccess(HttpDependencyProperties config, ExternalCalls calls,
                             ObservationGrpcClientInterceptor observation) {
        this.calls = calls;
        this.observation = observation;
        if (present(config.clientAuth()) && config.clientAuth().equals(config.bankAuth()))
            throw new IllegalArgumentException("Client and bank Auth must be separate endpoints");
        try {
            connect(Realm.CLIENT, config.clientAuth(), config.clientPermissions(), config);
            connect(Realm.BANK, config.bankAuth(), config.bankPermissions(), config);
        } catch (Exception ex) {
            close();
            throw new IllegalStateException("Invalid HTTP dependency TLS configuration", ex);
        }
    }

    private void connect(Realm realm, String authentication, String policy, HttpDependencyProperties p) throws Exception {
        if (!present(authentication) && !present(policy)) return;
        if (!present(authentication) || !present(policy) || !present(p.certificate()) || !present(p.privateKey()) || !present(p.ca()))
            throw new IllegalArgumentException("Configure both dependencies and client mTLS material");
        SslContext tls = GrpcSslContexts.forClient().protocols("TLSv1.3").trustManager(new File(p.ca()))
                .keyManager(new File(p.certificate()), new File(p.privateKey())).build();
        // These mTLS channels are built outside Spring's channel factory; reuse its
        // observation interceptor to create client spans and propagate trace context.
        auth.put(realm, NettyChannelBuilder.forTarget(authentication).sslContext(tls).maxInboundMessageSize(16384)
                .intercept(observation).build());
        permissions.put(realm, NettyChannelBuilder.forTarget(policy).sslContext(tls).maxInboundMessageSize(16384)
                .intercept(observation).build());
    }

    @Override
    public AccessIdentity authenticate(Realm realm, String token) {
        if (token == null || token.isBlank() || token.length() > 8192 || token.chars().anyMatch(Character::isWhitespace))
            throw RequestFailure.unauthenticated("INVALID_ACCESS_TOKEN");
        ManagedChannel channel = auth.get(realm);
        if (channel == null) throw RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        try {
            ResolveAccessContextResponse result = calls.call(() -> AccessContextServiceGrpc.newBlockingStub(channel).withDeadlineAfter(1500, TimeUnit.MILLISECONDS)
                    .resolveAccessContext(ResolveAccessContextRequest.newBuilder().setAccessToken(token)
                            .setExpectedAudience(realm == Realm.CLIENT ? "obs-corporate-api" : "obs-bank-corporate-api").build()));
            UUID user = identifier(result.getUserId()), session = identifier(result.getSessionId());
            UUID profile = result.getProfileId().isEmpty() ? null : identifier(result.getProfileId());
            UUID client = result.getLegalEntityId().isEmpty() ? null : identifier(result.getLegalEntityId());
            if (realm == Realm.CLIENT && (profile == null || client == null))
                throw RequestFailure.unauthenticated("INVALID_ACCESS_TOKEN");
            return new AccessIdentity(realm, user, session, profile, client);
        } catch (StatusRuntimeException ex) {
            throw failure(ex);
        } catch (IllegalArgumentException ex) {
            throw RequestFailure.unavailable("INVALID_ACCESS_CONTEXT");
        }
    }

    @Override
    public void requireMembership(AccessIdentity identity, UUID client) {
        if (identity == null || identity.realm() != Realm.CLIENT || identity.profileId() == null
                || client == null || !client.equals(identity.clientId()))
            throw RequestFailure.denied("ACCESS_DENIED");
        ManagedChannel channel = permissions.get(Realm.CLIENT);
        if (channel == null) throw RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        try {
            // Fresh membership decision on every request; no positive-result cache.
            ResolveProfileAccessResponse result = calls.call(() -> CorporateProfileAccessServiceGrpc.newBlockingStub(channel).withDeadlineAfter(1500, TimeUnit.MILLISECONDS)
                    .resolveProfileAccess(ResolveProfileAccessRequest.newBuilder().setUserId(identity.userId().toString())
                            .setProfileId(identity.profileId().toString()).build()));
            if (!result.getAllowed() || !identity.userId().toString().equals(result.getUserId())
                    || !identity.profileId().toString().equals(result.getProfileId())
                    || !client.toString().equals(result.getLegalEntityId()))
                throw RequestFailure.denied("ACCESS_DENIED");
        } catch (StatusRuntimeException ex) {
            throw failure(ex);
        }
    }

    @Override
    public void require(AccessIdentity identity, UUID client, Permission permission) {
        if (!allows(identity, client, permission)) throw RequestFailure.denied("ACCESS_DENIED");
    }

    @Override
    public boolean allows(AccessIdentity identity, UUID client, Permission permission) {
        if (identity.realm() == Realm.CLIENT && !Objects.equals(identity.clientId(), client)) return false;
        ManagedChannel channel = permissions.get(identity.realm());
        if (channel == null) throw RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        CheckProfilePermissionRequest.Builder request = CheckProfilePermissionRequest.newBuilder().setUserId(identity.userId().toString())
                .setFeatureCode(permission.featureCode()).setAction(permission.action());
        if (identity.profileId() != null) request.setProfileId(identity.profileId().toString());
        if (client != null) request.setLegalEntityId(client.toString());
        else request.setResourceType("CORPORATE_REGISTRY").setResourceId("corporate");
        try {
            CheckProfilePermissionResponse result = calls.call(() -> CorporateProfileAccessServiceGrpc.newBlockingStub(channel).withDeadlineAfter(1500, TimeUnit.MILLISECONDS)
                    .checkProfilePermission(request.build()));
            return result.getAllowed();
        } catch (StatusRuntimeException ex) {
            throw failure(ex);
        }
    }

    private UUID identifier(String value) {
        UUID id = UUID.fromString(value);
        if (id.version() != 7 || id.variant() != 2 || !id.toString().equals(value))
            throw new IllegalArgumentException();
        return id;
    }

    private RequestFailure failure(StatusRuntimeException ex) {
        return switch (ex.getStatus().getCode()) {
            case UNAUTHENTICATED -> RequestFailure.unauthenticated("INVALID_ACCESS_TOKEN");
            case PERMISSION_DENIED -> RequestFailure.denied("ACCESS_DENIED");
            default -> RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        };
    }

    private boolean present(String s) {
        return s != null && !s.isBlank();
    }

    @PreDestroy
    public void close() {
        auth.values().forEach(ManagedChannel::shutdownNow);
        permissions.values().forEach(ManagedChannel::shutdownNow);
    }
}
