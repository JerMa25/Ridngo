package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.yowyob.rideandgo.domain.model.KernelOrganizationRequest;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Mode application.auth.mode=fake : espace Kernel immédiatement prêt, identifiants stables par utilisateur. */
@Slf4j
public class FakeKernelOrganizationAdapter implements KernelOrganizationPort {

    @Override
    public Mono<BusinessActorRef> findMyBusinessActor() {
        return Mono.empty();
    }

    @Override
    public Mono<BusinessActorRef> createBusinessActor(Profile profile) {
        return Mono.just(new BusinessActorRef(derived(profile.userId(), "ba"), "APPROVED"));
    }

    @Override
    public Flux<OrganizationRef> findMyOrganizations() {
        return Flux.empty();
    }

    @Override
    public Mono<OrganizationRef> createOrganization(UUID businessActorId, UUID userId,
            KernelOrganizationRequest request) {
        log.info("🛠 MODE FAKE : organisation « {} » simulée pour {}", request.shortName(), userId);
        return Mono.just(new OrganizationRef(derived(userId, "org"), null, request.individualBusiness(), "APPROVED"));
    }

    @Override
    public Mono<String> uploadDocument(byte[] content, String filename, String category) {
        return Mono.just(UUID.randomUUID().toString());
    }

    @Override
    public Mono<Void> attachDocument(String targetType, UUID targetId, KernelOrganizationRequest.Document document) {
        return Mono.empty();
    }

    @Override
    public Flux<AgencyRef> findAgencies(UUID organizationId) {
        return Flux.empty();
    }

    @Override
    public Mono<AgencyRef> createAgency(UUID organizationId, Profile profile) {
        return Mono.just(new AgencyRef(derived(profile.userId(), "agency"), "APPROVED"));
    }

    @Override
    public Mono<Void> ensureServices(UUID organizationId, List<String> serviceCodes) {
        return Mono.empty();
    }

    @Override
    public Mono<Void> ensureOwnerRole(UUID userId, UUID organizationId, String roleCode) {
        return Mono.empty();
    }

    private static UUID derived(UUID userId, String kind) {
        return UUID.nameUUIDFromBytes((kind + ":" + userId).getBytes(StandardCharsets.UTF_8));
    }
}
