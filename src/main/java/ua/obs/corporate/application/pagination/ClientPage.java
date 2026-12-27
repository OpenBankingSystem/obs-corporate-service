package ua.obs.corporate.application.pagination;

import java.util.List;

import ua.obs.corporate.domain.model.Client;

/** nextPageToken is empty on the last page. */
public record ClientPage(List<Client> clients, String nextPageToken) {
    public ClientPage {
        clients = List.copyOf(clients);
    }
}
