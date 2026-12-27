package ua.obs.corporate.infrastructure.persistence.entity;

import java.io.Serializable;
import java.util.*;

import jakarta.persistence.*;

@Embeddable
public class MutationKey implements Serializable {
    @Column(name = "caller", length = 512, nullable = false)
    private String caller;
    @Column(name = "operation", length = 64, nullable = false)
    private String operation;
    @Column(name = "request_key", length = 128, nullable = false)
    private String requestKey;

    public MutationKey() {
    }

    public MutationKey(String caller, String operation, String requestKey) {
        this.caller = caller;
        this.operation = operation;
        this.requestKey = requestKey;
    }

    public String getCaller() {
        return caller;
    }

    public String getOperation() {
        return operation;
    }

    public String getRequestKey() {
        return requestKey;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MutationKey that && Objects.equals(caller, that.caller) && Objects.equals(operation, that.operation) && Objects.equals(requestKey, that.requestKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(caller, operation, requestKey);
    }
}
