package ua.obs.corporate.infrastructure.integration;

import io.grpc.Context;
import jakarta.annotation.PreDestroy;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.exception.RequestFailure;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/** Runs blocking dependency calls on virtual threads, preserving tracing and gRPC context. */
@Component
public final class ExternalCalls {
    private final SimpleAsyncTaskExecutor executor;

    public ExternalCalls() {
        executor = new SimpleAsyncTaskExecutor("corporate-external-");
        executor.setVirtualThreads(true);
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        executor.setTaskTerminationTimeout(2000);
        executor.setCancelRemainingTasksOnClose(true);
    }

    public <T> T call(Callable<T> operation) {
        Future<T> future = executor.submit(Context.current().wrap(operation));
        try {
            return future.get();
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw RequestFailure.unavailable("ACCESS_SERVICE_UNAVAILABLE");
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            if (ex.getCause() instanceof Error error) throw error;
            throw new IllegalStateException("External call failed", ex.getCause());
        }
    }

    @PreDestroy
    public void close() {
        executor.close();
    }
}
