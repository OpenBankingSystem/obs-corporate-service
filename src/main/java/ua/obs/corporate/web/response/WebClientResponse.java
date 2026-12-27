package ua.obs.corporate.web.response;

public record WebClientResponse(ClientSummaryResponse summary, ClientContactsResponse contacts, ClientRegistrationResponse registration,
                          ClientActivitiesResponse economicActivities) {
    }
