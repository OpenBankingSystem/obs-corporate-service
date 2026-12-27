package ua.obs.corporate.domain.model;

import java.time.LocalDate;

/** State registration; the date is a calendar date. */
public record ClientRegistration(String number, LocalDate date, String place) {
    public ClientRegistration {
        Require.optionalText(number, 255);
        Require.calendarDate(date);
        Require.optionalText(place, 255);
    }
}
