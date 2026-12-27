package ua.obs.corporate.infrastructure.integration;

import io.grpc.Context;
import io.grpc.Deadline;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import ua.obs.corporate.application.exception.RequestFailure;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;

class ExternalCallsTest {
    @Test
    void usesVirtualThreadAndPropagatesGrpcAndSecurityContexts() throws Exception {
        Context.Key<String> key = Context.key("test-request");
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        Context.CancellableContext context = Context.current().withValue(key, "request-1")
                .withDeadline(Deadline.after(10, TimeUnit.SECONDS), timer);
        UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated("user-1", null, java.util.List.of());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        ExternalCalls calls = new ExternalCalls();
        try {
            context.call(() -> calls.call(() -> {
                assertThat(Thread.currentThread().isVirtual()).isTrue();
                assertThat(key.get()).isEqualTo("request-1");
                assertThat(Context.current().getDeadline()).isSameAs(context.getDeadline());
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(authentication);
                return null;
            }));
            SecurityContextHolder.clearContext();
            calls.call(() -> {
                assertThat(key.get()).isNull();
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
                return null;
            });
        } finally {
            calls.close();
            SecurityContextHolder.clearContext();
            context.cancel(null);
            timer.shutdownNow();
        }
    }

    @Test
    void preservesDependencyFailure() {
        ExternalCalls calls = new ExternalCalls();
        try {
            io.grpc.StatusRuntimeException failure = io.grpc.Status.PERMISSION_DENIED.asRuntimeException();
            assertThatThrownBy(() -> calls.call(() -> { throw failure; })).isSameAs(failure);
        } finally { calls.close(); }
    }

    @Test
    void interruptsDependencyWhenCallerIsInterrupted() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicBoolean denied = new AtomicBoolean();
        ExternalCalls calls = new ExternalCalls();
        Thread caller = Thread.ofPlatform().unstarted(() -> {
            try {
                calls.call(() -> {
                    started.countDown();
                    try { new CountDownLatch(1).await(); }
                    finally { cancelled.countDown(); }
                    return null;
                });
            } catch (RequestFailure failure) {
                denied.set(true);
                interrupted.set(Thread.currentThread().isInterrupted());
            }
        });
        try {
            caller.start();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            caller.join(5000);
            assertThat(caller.isAlive()).isFalse();
            assertThat(cancelled.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(denied.get()).isTrue();
            assertThat(interrupted.get()).isTrue();
        } finally { caller.interrupt(); calls.close(); }
    }
}
