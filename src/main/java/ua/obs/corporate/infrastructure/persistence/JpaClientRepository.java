package ua.obs.corporate.infrastructure.persistence;

import jakarta.persistence.criteria.Predicate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientAddress;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientEconomicActivity;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientState;
import ua.obs.corporate.domain.repository.ClientLocking;
import ua.obs.corporate.domain.repository.ClientReader;
import ua.obs.corporate.domain.repository.ClientWriter;
import ua.obs.corporate.infrastructure.persistence.entity.ClientActivityEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientAddressEntity;
import ua.obs.corporate.infrastructure.persistence.entity.ClientEntity;
import ua.obs.corporate.infrastructure.persistence.repository.ClientActivityJpaRepository;
import ua.obs.corporate.infrastructure.persistence.repository.ClientAddressJpaRepository;
import ua.obs.corporate.infrastructure.persistence.repository.ClientJpaRepository;

@Repository
public class JpaClientRepository implements ClientReader, ClientLocking, ClientWriter {
    private static final String LEGAL = "LEGAL";
    private static final String POSTAL = "POSTAL";
    private final ClientJpaRepository clients;
    private final ClientAddressJpaRepository addresses;
    private final ClientActivityJpaRepository activities;

    public JpaClientRepository(ClientJpaRepository clients, ClientAddressJpaRepository addresses,
            ClientActivityJpaRepository activities) {
        this.clients = clients;
        this.addresses = addresses;
        this.activities = activities;
    }

    @Override
    public UUID add(Client client) {
        return PersistenceFailures.translate(() -> {
            ClientEntity entity = clients.saveAndFlush(new ClientEntity(client));
            writeRelations(entity.getId(), client.details());
            return entity.getId();
        });
    }

    @Override
    public void update(Client client) {
        PersistenceFailures.translate(() -> {
            ClientEntity entity = clients.findById(client.id()).orElseThrow();
            ClientDetails stored = hydrate(List.of(entity)).getFirst().details();
            entity.apply(client);
            clients.saveAndFlush(entity);
            if (!stored.equals(client.details())) {
                addresses.deleteByClientId(client.id());
                activities.deleteByClientId(client.id());
                addresses.flush();
                activities.flush();
                writeRelations(client.id(), client.details());
            }
            return null;
        });
    }

    @Override
    public Optional<Client> find(UUID id) {
        return clients.findById(id).map(this::hydrate);
    }

    @Override
    public Optional<Client> findForUpdate(UUID id) {
        return clients.findLockedById(id).map(this::hydrate);
    }

    @Override
    public Optional<Client> findByBankReference(ClientBankReference reference) {
        return clients.findByProviderCodeAndBankClientId(reference.providerCode(), reference.bankClientId()).map(this::hydrate);
    }

    @Override
    public List<Client> page(ClientKind kind, ClientState state, Instant afterCreated, UUID afterId, int limit) {
        Specification<ClientEntity> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (kind != null) predicates.add(cb.equal(root.get("kind"), kind));
            if (state != null) predicates.add(cb.equal(root.get("state"), state));
            if (afterId != null) predicates.add(cb.or(cb.greaterThan(root.get("createdAt"), afterCreated),
                    cb.and(cb.equal(root.get("createdAt"), afterCreated), cb.greaterThan(root.<UUID>get("id"), afterId))));
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return hydrate(clients.findAll(specification, PageRequest.of(0, limit, Sort.by("createdAt", "id"))).getContent());
    }

    private Client hydrate(ClientEntity entity) {
        return hydrate(List.of(entity)).getFirst();
    }

    private List<Client> hydrate(List<ClientEntity> entities) {
        if (entities.isEmpty()) return List.of();
        List<UUID> ids = entities.stream().map(ClientEntity::getId).toList();
        Map<UUID, Map<String, ClientAddress>> addressMap = new HashMap<>();
        for (ClientAddressEntity address : addresses.findByClientIdIn(ids))
            addressMap.computeIfAbsent(address.getClientId(), unused -> new HashMap<>()).put(address.getAddressType(), address.value());
        Map<UUID, ClientEconomicActivity> primary = new HashMap<>();
        Map<UUID, List<ClientEconomicActivity>> additional = new HashMap<>();
        List<ClientActivityEntity> activityRows = new ArrayList<>(activities.findByClientIdIn(ids));
        activityRows.sort(Comparator.comparing((ClientActivityEntity activity) -> activity.value().code()));
        for (ClientActivityEntity activity : activityRows) {
            if (activity.isPrimaryActivity()) primary.put(activity.getClientId(), activity.value());
            else additional.computeIfAbsent(activity.getClientId(), unused -> new ArrayList<>()).add(activity.value());
        }
        return entities.stream().map(entity -> {
            Map<String, ClientAddress> clientAddresses = addressMap.getOrDefault(entity.getId(), Map.of());
            return entity.toDomain(clientAddresses.get(LEGAL), clientAddresses.get(POSTAL), primary.get(entity.getId()),
                    additional.getOrDefault(entity.getId(), List.of()));
        }).toList();
    }

    private void writeRelations(UUID id, ClientDetails d) {
        if (d.legalAddress() != null) addresses.save(new ClientAddressEntity(id, LEGAL, d.legalAddress()));
        if (d.postalAddress() != null) addresses.save(new ClientAddressEntity(id, POSTAL, d.postalAddress()));
        if (d.primaryActivity() != null) activities.save(new ClientActivityEntity(id, d.primaryActivity(), true));
        for (ClientEconomicActivity activity : d.additionalActivities()) activities.save(new ClientActivityEntity(id, activity, false));
        addresses.flush();
        activities.flush();
    }
}
