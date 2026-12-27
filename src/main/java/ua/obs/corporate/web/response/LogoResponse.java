package ua.obs.corporate.web.response;

/** The image is served by the logo resource; digest changes with every new image and doubles as its ETag. */
public record LogoResponse(String mediaType, int size, String digest) { }
