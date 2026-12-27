package ua.obs.corporate.messaging;

import com.google.protobuf.InvalidProtocolBufferException;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.net.URI;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.port.ClientOnboardingUseCases;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.wire.ClientWireMapper;
import ua.obs.corporate.wire.WorkloadPermissions;
import ua.obs.messaging.*;

/**
 * Kafka adapter of the onboarding use cases: route and workload checks, protobuf in and out, and the reply contract.
 * Known registry refusals are durable REJECTED codes; any other failure leaves the command for a retry.
 */
@Component
@Import(MessagingConfiguration.class)
@ConditionalOnProperty(name="obs.messaging.enabled", havingValue="true")
public class OnboardingCommandHandler implements MessageHandler {
    private static final Logger LOG = LoggerFactory.getLogger(OnboardingCommandHandler.class);
    private final ClientOnboardingUseCases onboarding;
    private final ClientWireMapper mapper;
    private final WorkloadPermissions permissions;
    private final String caller;
    private final Tracer tracer;
    @Autowired
    public OnboardingCommandHandler(ClientOnboardingUseCases onboarding, ClientWireMapper mapper, WorkloadPermissions permissions,
            @Value("${corporate-onboarding.caller:}") String caller, ObjectProvider<Tracer> tracer) {
        this(onboarding, mapper, permissions, caller, tracer.getIfAvailable(() -> Tracer.NOOP));
    }
    public OnboardingCommandHandler(ClientOnboardingUseCases onboarding, ClientWireMapper mapper, WorkloadPermissions permissions,
            String caller, Tracer tracer) {
        if (!spiffe(caller)) throw new IllegalArgumentException("CORPORATE_ONBOARDING_CALLER_REQUIRED");
        this.onboarding=onboarding; this.mapper=mapper; this.permissions=permissions; this.caller=caller;
        this.tracer=tracer;
    }
    public OnboardingCommandHandler(ClientOnboardingUseCases onboarding, ClientWireMapper mapper, WorkloadPermissions permissions,
            String caller) {
        this(onboarding, mapper, permissions, caller, Tracer.NOOP);
    }
    @Override public MessageResult handle(ReliableMessage message, byte[] body) {
        // obs-messaging retains envelopes but not Kafka trace headers in its durable inbox.
        // This span covers processing, with the worker span as parent when one is active.
        Span span = tracer.nextSpan().name("corporate.onboarding.process").start();
        span.tag("messaging.system", "kafka").tag("messaging.operation", operation(message.operation()));
        identifier(span, "messaging.message.id", message.messageId());
        identifier(span, "messaging.workflow.id", message.workflowId());
        identifier(span, "messaging.command.id", message.commandId());
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            MessageResult result = process(message, body);
            span.tag("messaging.outcome", result.outcome());
            LOG.info("Onboarding command completed operation={} outcome={}", operation(message.operation()), result.outcome());
            return result;
        } catch (RuntimeException failure) {
            // Never put the request, decrypted body, caller or exception message into telemetry.
            span.tag("messaging.outcome", "RETRY").tag("error.type", failure.getClass().getSimpleName());
            span.error(new IllegalStateException("CORPORATE_COMMAND_RETRY"));
            try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
                LOG.warn("Onboarding command retry operation={}", operation(message.operation()));
            }
            throw failure;
        } finally {
            span.end();
        }
    }
    private MessageResult process(ReliableMessage message, byte[] body) {
        if (!"onboarding".equals(message.source()) || !"corporate".equals(message.target()) || !"COMMAND".equals(message.outcome()))
            return MessageResult.rejected("COMMAND_ROUTE_DENIED");
        try {
            return switch (message.operation()) {
                case "CORPORATE_VALIDATE" -> {
                    if (!permissions.readers().contains(caller)) yield MessageResult.rejected("WORKLOAD_ACCESS_DENIED");
                    ReadClientRequest request = ReadClientRequest.parseFrom(body);
                    yield MessageResult.success(mapper.client(onboarding.activeClient(mapper.clientId(request.getClientId()))).toByteArray());
                }
                case "CORPORATE_REGISTER_ACTIVE" -> {
                    if (!permissions.writers().contains(caller)) yield MessageResult.rejected("WORKLOAD_ACCESS_DENIED");
                    RegisterClientRequest request = RegisterClientRequest.parseFrom(body);
                    // The stable commandId is the registration key, so a redelivered command replays its receipts.
                    if (!message.commandId().equals(request.getIdempotencyKey())) yield MessageResult.rejected("IDEMPOTENCY_KEY_MISMATCH");
                    if (!request.hasDetails()) yield MessageResult.rejected("COMMAND_PAYLOAD_INVALID");
                    yield MessageResult.success(mapper.client(onboarding.registerActive(caller, message.commandId(), body,
                            mapper.details(request.getDetails()))).toByteArray());
                }
                default -> MessageResult.rejected("COMMAND_OPERATION_UNSUPPORTED");
            };
        } catch (InvalidProtocolBufferException ex) { return MessageResult.rejected("COMMAND_PAYLOAD_INVALID"); }
        catch (RegistryProblem ex) { return MessageResult.rejected(rejection(ex)); }
        catch (RuntimeException ex) { throw new IllegalStateException("CORPORATE_COMMAND_RETRY"); }
    }
    private static String operation(String value) {
        return "CORPORATE_VALIDATE".equals(value) || "CORPORATE_REGISTER_ACTIVE".equals(value) ? value : "UNSUPPORTED";
    }
    private static void identifier(Span span, String key, String value) {
        try {
            if (value != null && UUID.fromString(value).toString().equals(value)) span.tag(key, value);
        } catch (IllegalArgumentException ignored) { }
    }
    /** Onboarding stores the code verbatim; COMPANY_NOT_ACTIVE predates the registry reason and is kept unchanged. */
    private static String rejection(RegistryProblem problem) {
        return problem.reason() == RegistryProblem.Reason.NOT_ACTIVE ? "COMPANY_NOT_ACTIVE" : "CORPORATE_" + problem.reason().name();
    }
    private static boolean spiffe(String caller) {
        try {
            URI uri = URI.create(caller);
            return caller.length() <= 512 && "spiffe".equals(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getQuery() == null && uri.getFragment() == null;
        } catch (RuntimeException ex) { return false; }
    }
}
