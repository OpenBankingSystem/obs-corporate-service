package ua.obs.corporate.web.response;

import java.time.LocalDate;

public record StateRegistrationResponse(String number, LocalDate date, String place) { }
