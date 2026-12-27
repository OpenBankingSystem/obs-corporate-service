package ua.obs.corporate.web.response;

/** The fields a company edits itself; revision is the expectedRevision of the next change. */
public record CompanyPresentationResponse(String phone, String website, String description, LogoResponse logo, long revision) { }
