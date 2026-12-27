package ua.obs.corporate.web.request;

import jakarta.validation.constraints.*;

/** Full replacement of the self-service fields; an absent or blank value clears the stored one. */
public record UpdatePresentationRequest(@Min(1) long expectedRevision, @Size(max = 32) String phone,
                                        @Size(max = 255) String website, @Size(max = 2000) String description) { }
