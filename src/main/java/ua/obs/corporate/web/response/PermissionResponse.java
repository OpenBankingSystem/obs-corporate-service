package ua.obs.corporate.web.response;

/** One row of the permission table; featureCode and action are the pair stored by the access service. */
public record PermissionResponse(String featureCode, String action, String title, String description, boolean granted) { }
