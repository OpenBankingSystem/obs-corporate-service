package ua.obs.corporate.domain.model;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Pattern;

import ua.obs.corporate.domain.exception.RegistryProblem;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST;

/** Field rules of the value objects. Every violation is an INVALID_REQUEST, whichever channel built the value. */
final class Require {
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");
    private static final String ATOM = "[a-z0-9!#$%&'*+/=?^_`{|}~\\u0080-\\uFFFF-]+";
    private static final Pattern EMAIL_LOCAL = Pattern.compile(ATOM + "(?:\\." + ATOM + ")*", Pattern.CASE_INSENSITIVE);
    private static final String LABEL = "[a-z0-9\\u0080-\\uFFFF](?:[a-z0-9\\u0080-\\uFFFF-]*[a-z0-9\\u0080-\\uFFFF])?";
    private static final Pattern EMAIL_DOMAIN = Pattern.compile(LABEL + "(?:\\." + LABEL + ")*|\\[[0-9a-f:.]+]", Pattern.CASE_INSENSITIVE);

    private Require() { }

    static void present(Object value) {
        if (value == null) throw invalid();
    }

    /** Not blank, at most the given number of UTF-16 units and without NUL, which PostgreSQL text cannot store. */
    static void text(String value, int maximum) {
        if (value == null || value.trim().isEmpty()) throw invalid();
        optionalText(value, maximum);
    }

    static void optionalText(String value, int maximum) {
        if (value != null && (value.length() > maximum || value.indexOf('\0') >= 0)) throw invalid();
    }

    /** Uppercase ISO 3166-1 alpha-2. */
    static void countryCode(String value) {
        if (value == null || !COUNTRY.matcher(value).matches()) throw invalid();
    }

    /** Years 1 to 9999, the range of the wire CivilDate. */
    static void calendarDate(LocalDate value) {
        if (value != null && (value.getYear() < 1 || value.getYear() > 9999)) throw invalid();
    }

    /** Dot-atom local part of at most 64 units and a host name or address literal; an empty value means no email. */
    static void email(String value) {
        optionalText(value, 255);
        if (value == null || value.isEmpty()) return;
        int at = value.lastIndexOf('@');
        if (at < 1 || at == value.length() - 1) throw invalid();
        String local = value.substring(0, at);
        String domain = value.substring(at + 1);
        if (local.length() > 64 || !EMAIL_LOCAL.matcher(local).matches() || !EMAIL_DOMAIN.matcher(domain).matches()) throw invalid();
    }

    /** Absolute http or https address with a host, possibly internationalized, without credentials, at most 255 units. */
    static void website(String value) {
        if (value == null) return;
        if (value.length() > 255 || value.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) throw invalid();
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String authority = uri.getRawAuthority();
            if (!(scheme.equals("https") || scheme.equals("http")) || authority == null || authority.contains("@")) throw invalid();
            // java.net.URI leaves a non-ASCII host unparsed, so it is checked in its IDNA form.
            if (uri.getHost() == null && IDN.toASCII(authority.replaceFirst(":[0-9]{1,5}$", ""), IDN.USE_STD3_ASCII_RULES).isEmpty())
                throw invalid();
        } catch (URISyntaxException | IllegalArgumentException ex) {
            throw invalid();
        }
    }

    /** Free text of at most 2000 units; line breaks and tabs are kept, other control characters are rejected. */
    static void description(String value) {
        if (value == null) return;
        if (value.length() > 2000 || value.trim().isEmpty()
                || value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) throw invalid();
    }

    static RegistryProblem invalid() {
        return new RegistryProblem(INVALID_REQUEST);
    }
}
