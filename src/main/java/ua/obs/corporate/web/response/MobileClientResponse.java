package ua.obs.corporate.web.response;

public record MobileClientResponse(ClientSummaryResponse summary, ClientContactsResponse contacts, ClientRegistrationResponse registration,
                             ClientActivitiesResponse economicActivities) {
    }
