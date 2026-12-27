package ua.obs.corporate.application.pagination;

/** Opaque positions bound to a caller/filter scope; invalid or expired tokens are INVALID_REQUEST. */
public interface PageCursors {
    String write(PagePosition position, String scope);
    PagePosition read(String token, String scope);
}
