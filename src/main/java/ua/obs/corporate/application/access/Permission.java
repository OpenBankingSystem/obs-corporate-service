package ua.obs.corporate.application.access;

/** A featureCode/action pair checked by the access service; Corporate defines what each pair allows. */
public interface Permission {
    String featureCode();

    String action();
}
