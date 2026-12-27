package ua.obs.corporate.web.response;

import java.util.List;

public record ClientActivitiesResponse(EconomicActivityResponse primaryActivity, List<EconomicActivityResponse> additionalActivities) { }
