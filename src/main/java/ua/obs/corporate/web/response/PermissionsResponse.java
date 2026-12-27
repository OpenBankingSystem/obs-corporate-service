package ua.obs.corporate.web.response;

import java.util.List;

public record PermissionsResponse(int catalogueVersion, List<PermissionResponse> permissions) { }
