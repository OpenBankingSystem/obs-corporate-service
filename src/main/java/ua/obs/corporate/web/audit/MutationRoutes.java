package ua.obs.corporate.web.audit;

import jakarta.servlet.http.HttpServletRequest;

import ua.obs.corporate.application.journal.ClientChange;

/** REST mutation routes, so refusals before the application service are audited as the attempted change. */
public final class MutationRoutes {
    /** channel is the audit channel used when the caller could not be authenticated. */
    public record Route(ClientChange change, String channel) { }

    private static final String BANK = "/api/bank/v1/corporate/clients/";
    private static final String WEB = "/api/web/v1/corporate/current/";
    private static final String MOBILE = "/api/mobile/v1/corporate/current/";

    private MutationRoutes() { }

    /** Null for reads and for paths outside the corporate API. */
    public static Route route(HttpServletRequest request) {
        String path = request.getServletPath();
        String method = request.getMethod();
        if (path.startsWith(BANK)) return route(bank(method, path), "BACKOFFICE");
        if (path.startsWith(WEB)) return route(company(method, path.substring(WEB.length())), "WEB");
        if (path.startsWith(MOBILE)) return route(company(method, path.substring(MOBILE.length())), "MOBILE");
        return null;
    }

    private static ClientChange bank(String method, String path) {
        return switch (method) {
            case "PUT" -> path.endsWith("/details") ? ClientChange.REPLACE_DETAILS
                    : path.endsWith("/state") ? ClientChange.CHANGE_STATE
                    : path.endsWith("/logo") ? ClientChange.REPLACE_LOGO : null;
            case "DELETE" -> path.endsWith("/logo") ? ClientChange.REMOVE_LOGO : null;
            default -> null;
        };
    }

    private static ClientChange company(String method, String resource) {
        return switch (method) {
            case "PUT" -> resource.equals("presentation") ? ClientChange.REPLACE_PRESENTATION
                    : resource.equals("logo") ? ClientChange.REPLACE_LOGO : null;
            case "DELETE" -> resource.equals("logo") ? ClientChange.REMOVE_LOGO : null;
            default -> null;
        };
    }

    private static Route route(ClientChange change, String channel) {
        return change == null ? null : new Route(change, channel);
    }
}
