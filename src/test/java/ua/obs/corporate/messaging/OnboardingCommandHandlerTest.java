package ua.obs.corporate.messaging;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.service.ClientOnboarding;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.wire.ClientWireMapper;
import ua.obs.corporate.wire.WorkloadPermissions;
import ua.obs.messaging.*;

class OnboardingCommandHandlerTest {
    static final String CALLER="spiffe://obs.test/onboarding";
    final ClientOnboarding onboarding=mock(ClientOnboarding.class);
    final ClientWireMapper mapper=mock(ClientWireMapper.class);
    final OnboardingCommandHandler handler=new OnboardingCommandHandler(onboarding,mapper,new WorkloadPermissions(Set.of(CALLER),Set.of(CALLER),Set.of()),CALLER);
    @Test void registrationDelegatesToTheUseCaseWithTheCommandIdAsKey() throws Exception {
        ReliableMessage command=command("CORPORATE_REGISTER_ACTIVE");
        RegisterClientRequest request=RegisterClientRequest.newBuilder().setIdempotencyKey(command.commandId()).setDetails(ClientDetails.getDefaultInstance()).build();
        Client active=mock(Client.class); UUID id=ReliableMessages.newId();
        when(onboarding.registerActive(eq(CALLER),eq(command.commandId()),eq(request.toByteArray()),any())).thenReturn(active);
        CorporateClient response=CorporateClient.newBuilder().setClientId(id.toString()).setState(ClientState.CLIENT_STATE_ACTIVE).build(); when(mapper.client(active)).thenReturn(response);
        MessageResult first=handler.handle(command,request.toByteArray()); MessageResult replay=handler.handle(command,request.toByteArray());
        assertThat(first.outcome()).isEqualTo("SUCCESS");
        assertThat(CorporateClient.parseFrom(first.body())).isEqualTo(response); assertThat(replay.body()).isEqualTo(first.body());
        verify(onboarding,times(2)).registerActive(eq(CALLER),eq(command.commandId()),eq(request.toByteArray()),any());
    }
    @Test void malformedRegistrationIsRejectedBeforeTheUseCase() {
        ReliableMessage command=command("CORPORATE_REGISTER_ACTIVE");
        byte[] otherKey=RegisterClientRequest.newBuilder().setIdempotencyKey("other").setDetails(ClientDetails.getDefaultInstance()).build().toByteArray();
        byte[] noDetails=RegisterClientRequest.newBuilder().setIdempotencyKey(command.commandId()).build().toByteArray();
        assertThat(reason(handler.handle(command,otherKey))).isEqualTo("IDEMPOTENCY_KEY_MISMATCH");
        assertThat(reason(handler.handle(command,noDetails))).isEqualTo("COMMAND_PAYLOAD_INVALID");
        assertThat(reason(handler.handle(command,new byte[]{(byte)0xff}))).isEqualTo("COMMAND_PAYLOAD_INVALID");
        verifyNoInteractions(onboarding);
    }
    @Test void validationKeepsTheRejectionCodesStoredByOnboarding() {
        ReliableMessage command=command("CORPORATE_VALIDATE"); UUID id=ReliableMessages.newId(); ReadClientRequest request=ReadClientRequest.newBuilder().setClientId(id.toString()).build();
        when(mapper.clientId(id.toString())).thenReturn(id);
        when(onboarding.activeClient(id)).thenThrow(new RegistryProblem(RegistryProblem.Reason.NOT_ACTIVE));
        assertThat(reason(handler.handle(command,request.toByteArray()))).isEqualTo("COMPANY_NOT_ACTIVE");
        doThrow(new RegistryProblem(RegistryProblem.Reason.NOT_FOUND)).when(onboarding).activeClient(id);
        assertThat(reason(handler.handle(command,request.toByteArray()))).isEqualTo("CORPORATE_NOT_FOUND");
        doThrow(new DataAccessResourceFailureException("private SQL")).when(onboarding).activeClient(id);
        assertThatThrownBy(() -> handler.handle(command,request.toByteArray())).hasMessage("CORPORATE_COMMAND_RETRY").hasNoCause();
    }
    @Test void routeAndWorkloadAllowlistsAreCheckedFirst() {
        OnboardingCommandHandler denied=new OnboardingCommandHandler(onboarding,mapper,new WorkloadPermissions(Set.of(CALLER),Set.of(),Set.of()),CALLER);
        assertThat(reason(denied.handle(command("CORPORATE_REGISTER_ACTIVE"),new byte[0]))).isEqualTo("WORKLOAD_ACCESS_DENIED");
        String id=ReliableMessages.newId().toString();
        ReliableMessage foreign=new ReliableMessage(id,ReliableMessages.newId().toString(),id,"payments","corporate","CORPORATE_VALIDATE","COMMAND","");
        assertThat(reason(handler.handle(foreign,new byte[0]))).isEqualTo("COMMAND_ROUTE_DENIED");
        assertThat(reason(handler.handle(command("CORPORATE_DELETE"),new byte[0]))).isEqualTo("COMMAND_OPERATION_UNSUPPORTED");
        verifyNoInteractions(onboarding,mapper);
    }
    static String reason(MessageResult result) {
        assertThat(result.outcome()).isEqualTo("REJECTED");
        return new String(result.body(),StandardCharsets.UTF_8);
    }
    static ReliableMessage command(String operation) { String id=ReliableMessages.newId().toString(); return new ReliableMessage(id,ReliableMessages.newId().toString(),id,"onboarding","corporate",operation,"COMMAND",""); }
}
