package ua.obs.corporate.application.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.corporate.application.pagination.ClientPage;
import ua.obs.corporate.application.pagination.PageCursors;
import ua.obs.corporate.application.pagination.PagePosition;
import ua.obs.corporate.application.port.ClientRegistryQueries;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.*;
import ua.obs.corporate.domain.repository.ClientLogoReader;
import ua.obs.corporate.domain.repository.ClientReader;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.*;

/** Consistent registry snapshots and scoped pagination, independent of mutation storage. */
@Service
public class RegistryQueries implements ClientRegistryQueries {
    private final ClientReader clients;
    private final ClientLogoReader logos;
    private final PageCursors cursors;

    public RegistryQueries(ClientReader clients, ClientLogoReader logos, PageCursors cursors) {
        this.clients = clients;
        this.logos = logos;
        this.cursors = cursors;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Client read(UUID id) {
        return clients.find(id).orElseThrow(() -> new RegistryProblem(NOT_FOUND));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Client locate(ClientBankReference reference) {
        return clients.findByBankReference(reference).orElseThrow(() -> new RegistryProblem(NOT_FOUND));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ClientLogoImage logo(UUID id) {
        return logos.findLogo(id).orElseThrow(() -> new RegistryProblem(NOT_FOUND));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ClientPage browse(String caller, int size, String token, ClientKind kind, ClientState state) {
        if (size < 0 || size > 100 || token.length() > 128) throw new RegistryProblem(INVALID_REQUEST);
        int limit = size == 0 ? 50 : size;
        String scope = "corporate-page-v1:" + caller + ":" + kind + ":" + state;
        PagePosition position = token.isEmpty() ? null : cursors.read(token, scope);
        List<Client> records = clients.page(kind, state, position == null ? null : position.createdAt(),
                position == null ? null : position.id(), limit + 1);
        List<Client> page = records.subList(0, Math.min(records.size(), limit));
        String next = "";
        if (records.size() > limit) {
            Client last = page.getLast();
            next = cursors.write(new PagePosition(last.createdAt(), last.id()), scope);
        }
        return new ClientPage(page, next);
    }

}
