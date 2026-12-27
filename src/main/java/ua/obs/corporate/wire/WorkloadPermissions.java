package ua.obs.corporate.wire;

import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Workload allowlists shared by the gRPC and Kafka adapters; a delegated workload never holds system access. */
@ConfigurationProperties("corporate.workloads")
public record WorkloadPermissions(Set<String> readers, Set<String> writers, Set<String> delegatedReaders) {
    public WorkloadPermissions {
        readers = readers == null ? Set.of() : Set.copyOf(readers);
        writers = writers == null ? Set.of() : Set.copyOf(writers);
        delegatedReaders = delegatedReaders == null ? Set.of() : Set.copyOf(delegatedReaders);
        if (!java.util.Collections.disjoint(delegatedReaders, readers) || !java.util.Collections.disjoint(delegatedReaders, writers))
            throw new IllegalArgumentException("Delegated workloads must not have privileged system access");
    }
}
