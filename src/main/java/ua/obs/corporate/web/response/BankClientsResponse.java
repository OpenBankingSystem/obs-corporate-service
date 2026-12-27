package ua.obs.corporate.web.response;

import java.util.List;

public record BankClientsResponse(List<BankClientResponse> clients, String nextPageToken) {
    }
