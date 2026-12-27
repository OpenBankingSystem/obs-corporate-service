package ua.obs.corporate.web;

import java.io.InputStream;

import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.port.CurrentClientQueries;
import ua.obs.corporate.application.port.ClientSelfServiceUseCases;
import ua.obs.corporate.web.mapper.ClientRequestMapper;
import ua.obs.corporate.web.mapper.ClientViewMapper;
import ua.obs.corporate.web.request.UpdatePresentationRequest;
import ua.obs.corporate.web.response.*;
import ua.obs.corporate.web.security.CurrentUser;

@RestController
@RequestMapping("/api/mobile/v1/corporate/current")
public final class MobileCorporateController {
    private final CurrentClientQueries queries;
    private final ClientSelfServiceUseCases selfService;
    private final ClientRequestMapper requests;
    private final ClientViewMapper views;

    public MobileCorporateController(CurrentClientQueries queries, ClientSelfServiceUseCases selfService, ClientRequestMapper requests,
                                     ClientViewMapper views) {
        this.queries = queries;
        this.selfService = selfService;
        this.requests = requests;
        this.views = views;
    }

    @GetMapping
    public MobileClientResponse card(@CurrentUser AccessIdentity identity) {
        return views.mobile(queries.current(identity));
    }

    @GetMapping("/summary")
    public ClientSummaryResponse summary(@CurrentUser AccessIdentity identity) {
        return views.summary(queries.current(identity));
    }

    @GetMapping("/contacts")
    public ClientContactsResponse contacts(@CurrentUser AccessIdentity identity) {
        return views.contacts(queries.current(identity));
    }

    @GetMapping("/registration")
    public ClientRegistrationResponse registration(@CurrentUser AccessIdentity identity) {
        return views.registration(queries.current(identity));
    }

    @GetMapping("/economic-activities")
    public ClientActivitiesResponse activities(@CurrentUser AccessIdentity identity) {
        return views.activities(queries.current(identity));
    }

    @GetMapping("/logo")
    public ResponseEntity<byte[]> logo(@CurrentUser AccessIdentity identity) {
        return views.image(queries.currentLogo(identity));
    }

    @GetMapping("/presentation")
    public CompanyPresentationResponse presentation(@CurrentUser AccessIdentity identity) {
        return views.presentation(queries.current(identity));
    }

    @PutMapping("/presentation")
    public CompanyPresentationResponse replacePresentation(@CurrentUser AccessIdentity identity, @RequestHeader("Idempotency-Key") String key,
                                                           @Valid @RequestBody UpdatePresentationRequest request) {
        return views.presentation(selfService.replacePresentation(identity, key, requests.presentation(request)));
    }

    @PutMapping(path = "/logo", consumes = "image/*")
    public CompanyPresentationResponse replaceLogo(@CurrentUser AccessIdentity identity, @RequestHeader("Idempotency-Key") String key,
                                                   @RequestParam long expectedRevision,
                                                   @RequestHeader(HttpHeaders.CONTENT_TYPE) String contentType, InputStream content) {
        return views.presentation(selfService.replaceLogo(identity, key, requests.logo(expectedRevision, contentType, content)));
    }

    @DeleteMapping("/logo")
    public CompanyPresentationResponse removeLogo(@CurrentUser AccessIdentity identity, @RequestHeader("Idempotency-Key") String key,
                                                  @RequestParam long expectedRevision) {
        return views.presentation(selfService.removeLogo(identity, key, requests.logoRemoval(expectedRevision)));
    }

    @GetMapping("/permissions")
    public PermissionsResponse permissions(@CurrentUser AccessIdentity identity) {
        return views.permissions(selfService.permissions(identity));
    }
}
