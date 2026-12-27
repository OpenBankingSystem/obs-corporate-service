package ua.obs.corporate.domain.model;

public enum ClientState {
        PENDING, ACTIVE, SUSPENDED, CLOSED;

        public boolean permits(ClientState next) {
            if (this == next) return true;
            return switch (this) {
                case PENDING -> next == ACTIVE || next == CLOSED;
                case ACTIVE -> next == SUSPENDED || next == CLOSED;
                case SUSPENDED -> next == ACTIVE || next == CLOSED;
                case CLOSED -> false;
            };
        }
    }
