package ua.obs.corporate.application.port;

/** The update capabilities used by bank managers; registration belongs to onboarding. */
public interface ManagedClientChanges extends ClientDetailsUpdates, ClientStateChanges, ClientLogoUpdates {
}
