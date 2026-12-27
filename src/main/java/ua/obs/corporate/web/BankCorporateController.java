package ua.obs.corporate.web;

import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.port.BankClientUseCases;
import ua.obs.corporate.web.mapper.ClientRequestMapper;
import ua.obs.corporate.web.mapper.ClientViewMapper;
import ua.obs.corporate.web.request.UpdateClientDetailsRequest;
import ua.obs.corporate.web.request.UpdateClientStateRequest;
import ua.obs.corporate.web.response.BankClientResponse;
import ua.obs.corporate.web.response.BankClientsResponse;
import ua.obs.corporate.web.security.CurrentUser;

@PreAuthorize("@bankAuthorization.isAdmin(authentication)")
@RestController
@RequestMapping("/api/bank/v1/corporate/clients")
public class BankCorporateController {
    private final BankClientUseCases clients;
    private final ClientRequestMapper requests;
    private final ClientViewMapper views;

    public BankCorporateController(BankClientUseCases clients, ClientRequestMapper requests, ClientViewMapper views) {
        this.clients = clients;
        this.requests = requests;
        this.views = views;
    }

    @GetMapping
    public BankClientsResponse browse(@CurrentUser AccessIdentity identity,
                                      @RequestParam(defaultValue = "50") int pageSize, @RequestParam(defaultValue = "") String pageToken,
                                      @RequestParam(required = false) String kind, @RequestParam(required = false) String state) {
        return views.bankPage(clients.browse(identity, requests.browse(pageSize, pageToken, kind, state)));
    }

    @GetMapping("/{clientRef}")
    public BankClientResponse read(@CurrentUser AccessIdentity identity, @PathVariable String clientRef) {
        return views.bank(clients.read(identity, clientRef));
    }

    @PutMapping("/{clientRef}/details")
    public BankClientResponse replace(@CurrentUser AccessIdentity identity, @PathVariable String clientRef,
                                      @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody UpdateClientDetailsRequest request) {
        return views.bank(clients.replaceDetails(identity, clientRef, key, requests.details(request)));
    }

    @PutMapping("/{clientRef}/state")
    public BankClientResponse state(@CurrentUser AccessIdentity identity, @PathVariable String clientRef,
                                    @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody UpdateClientStateRequest request) {
        return views.bank(clients.changeState(identity, clientRef, key, requests.state(request)));
    }

    @GetMapping("/{clientRef}/logo")
    public ResponseEntity<byte[]> logo(@CurrentUser AccessIdentity identity, @PathVariable String clientRef) {
        return views.image(clients.logo(identity, clientRef));
    }

    @PutMapping(path = "/{clientRef}/logo", consumes = "image/*")
    public BankClientResponse replaceLogo(@CurrentUser AccessIdentity identity, @PathVariable String clientRef,
                                          @RequestHeader("Idempotency-Key") String key, @RequestParam long expectedRevision,
                                          @RequestHeader(HttpHeaders.CONTENT_TYPE) String contentType, InputStream content) {
        return views.bank(clients.replaceLogo(identity, clientRef, key, requests.logo(expectedRevision, contentType, content)));
    }

    @DeleteMapping("/{clientRef}/logo")
    public BankClientResponse removeLogo(@CurrentUser AccessIdentity identity, @PathVariable String clientRef,
                                         @RequestHeader("Idempotency-Key") String key, @RequestParam long expectedRevision) {
        return views.bank(clients.removeLogo(identity, clientRef, key, requests.logoRemoval(expectedRevision)));
    }
}
