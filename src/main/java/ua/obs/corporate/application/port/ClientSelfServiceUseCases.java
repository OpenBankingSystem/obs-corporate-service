package ua.obs.corporate.application.port;

import java.util.List;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.PermissionGrant;
import ua.obs.corporate.application.command.RemoveClientLogo;
import ua.obs.corporate.application.command.ReplaceClientLogo;
import ua.obs.corporate.application.command.ReplaceClientPresentation;
import ua.obs.corporate.domain.model.Client;

public interface ClientSelfServiceUseCases {
    List<PermissionGrant> permissions(AccessIdentity identity);
    Client replacePresentation(AccessIdentity identity, String key, ReplaceClientPresentation command);
    Client replaceLogo(AccessIdentity identity, String key, ReplaceClientLogo command);
    Client removeLogo(AccessIdentity identity, String key, RemoveClientLogo command);
}
