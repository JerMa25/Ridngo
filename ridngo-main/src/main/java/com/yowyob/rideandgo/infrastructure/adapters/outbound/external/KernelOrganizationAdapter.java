package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yowyob.rideandgo.domain.model.KernelSpaceCodes;
import com.yowyob.rideandgo.domain.exception.KernelApprovalPendingException;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOrganizationApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOrganizationApiClient.Envelope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Crée l'espace Kernel d'un utilisateur avec son propre token : business actor individuel, organisation
 * freelance (isIndividualBusiness) et agence principale. Les réponses Kernel sont traduites en refs du domaine ;
 * un refus lié à la gouvernance (business actor ou organisation non validés) devient
 * KernelApprovalPendingException, les autres refus une IllegalStateException portant le message du Kernel.
 */
@Slf4j
public class KernelOrganizationAdapter implements KernelOrganizationPort {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final KernelOrganizationApiClient client;
    private final String organizationService;
    private final String legalForm;

    public KernelOrganizationAdapter(KernelOrganizationApiClient client, String organizationService,
            String legalForm) {
        this.client = client;
        this.organizationService = organizationService;
        this.legalForm = legalForm == null || legalForm.isBlank() ? null : legalForm.trim();
    }

    // ─── Business actor ───────────────────────────────────────────────────────

    @Override
    public Mono<BusinessActorRef> findMyBusinessActor() {
        return client.myBusinessActor()
                .mapNotNull(Envelope::data)
                .filter(actor -> actor.id() != null)
                .map(actor -> new BusinessActorRef(UUID.fromString(actor.id()), actor.governanceStatus()))
                // pas encore de business actor : 404 (ou data vide) selon la version du Kernel
                .onErrorResume(WebClientResponseException.class, e -> e.getStatusCode() == HttpStatus.NOT_FOUND
                        ? Mono.empty()
                        : Mono.error(translate(e, "lecture du profil business")));
    }

    @Override
    public Mono<BusinessActorRef> createBusinessActor(Profile profile) {
        var request = new KernelOrganizationApiClient.BusinessActorRequest(
                KernelSpaceCodes.businessActorCode(profile.userId()),
                true, // personne physique : pas de NIU ni de registre de commerce exigés
                true, false, true,
                "BUSINESS_ACTOR", "OWNER",
                profile.displayName(),
                profile.phone(),
                "Membre Ride&Go");
        return client.onboardBusinessActor(request)
                .mapNotNull(Envelope::data)
                .filter(actor -> actor.id() != null)
                .switchIfEmpty(Mono.error(new IllegalStateException("Réponse Kernel invalide (business actor).")))
                .map(actor -> new BusinessActorRef(UUID.fromString(actor.id()), actor.governanceStatus()))
                // déjà existant (double clic, autre application Yowyob) : on le relit
                .onErrorResume(WebClientResponseException.class, e -> e.getStatusCode() == HttpStatus.CONFLICT
                        ? findMyBusinessActor().switchIfEmpty(Mono.error(translate(e, "création du profil business")))
                        : Mono.error(translate(e, "création du profil business")));
    }

    // ─── Organisation freelance ───────────────────────────────────────────────

    @Override
    public Flux<OrganizationRef> findMyOrganizations() {
        return client.myOrganizations()
                .flatMapIterable(env -> env == null || env.data() == null ? List.of() : env.data())
                .filter(org -> org.id() != null)
                .map(org -> new OrganizationRef(UUID.fromString(org.id()), org.code(), org.isIndividualBusiness(),
                        org.governanceStatus()))
                .onErrorResume(WebClientResponseException.class, e -> e.getStatusCode() == HttpStatus.NOT_FOUND
                        ? Flux.empty()
                        : Flux.error(translate(e, "lecture de vos organisations")));
    }

    @Override
    public Mono<OrganizationRef> createOrganization(UUID businessActorId, Profile profile) {
        String name = profile.displayName();
        var request = new KernelOrganizationApiClient.OrganizationRequest(
                businessActorId.toString(),
                KernelSpaceCodes.organizationCode(profile.userId()),
                organizationService,
                true, // organisation freelance (entreprise individuelle)
                profile.email(),
                truncate(name, 60),
                truncate(name + " — Ride&Go", 150),
                "Organisation freelance Ride&Go de " + name,
                legalForm,
                true);
        return client.createOrganization(request)
                .mapNotNull(Envelope::data)
                .filter(org -> org.id() != null)
                .switchIfEmpty(Mono.error(new IllegalStateException("Réponse Kernel invalide (organisation).")))
                .map(org -> new OrganizationRef(UUID.fromString(org.id()), org.code(), org.isIndividualBusiness(),
                        org.governanceStatus()))
                .onErrorResume(WebClientResponseException.class, e -> {
                    // 403 : le token n'a pas encore organizations:write (business actor validé après son émission)
                    // 409 BUSINESS_ACTOR_NOT_APPROVED : business actor pas encore approuvé par la gouvernance
                    if (e.getStatusCode() == HttpStatus.FORBIDDEN || isNotApproved(e)) {
                        log.warn("⏳ Kernel — organisation freelance de {} refusée (business actor {}) : {} — {}",
                                profile.userId(), businessActorId, e.getStatusCode(), e.getResponseBodyAsString());
                        return Mono.error(new KernelApprovalPendingException(isNotApproved(e)
                                ? "Votre profil business doit être approuvé par un administrateur Yowyob avant la "
                                        + "création de votre organisation RidnGo."
                                : "Votre compte Yowyob n'a pas encore le droit de créer une organisation "
                                        + "(organizations:write) : reconnectez-vous une fois votre profil business "
                                        + "approuvé."));
                    }
                    return Mono.error(translate(e, "création de votre organisation freelance"));
                });
    }

    // ─── Agence ───────────────────────────────────────────────────────────────

    @Override
    public Flux<AgencyRef> findAgencies(UUID organizationId) {
        String org = organizationId.toString();
        return client.agencies(org, org)
                .flatMapIterable(env -> env == null || env.data() == null ? List.of() : env.data())
                .filter(agency -> agency.id() != null)
                .map(agency -> new AgencyRef(UUID.fromString(agency.id()), agency.governanceStatus(),
                        Boolean.TRUE.equals(agency.isHeadquarter()), !Boolean.FALSE.equals(agency.active())))
                .onErrorResume(WebClientResponseException.class, e -> e.getStatusCode() == HttpStatus.NOT_FOUND
                        ? Flux.empty()
                        : Flux.error(translate(e, "lecture de votre agence")));
    }

    @Override
    public Mono<AgencyRef> createAgency(UUID organizationId, Profile profile) {
        String org = organizationId.toString();
        String name = profile.displayName();
        var request = new KernelOrganizationApiClient.AgencyRequest(
                KernelSpaceCodes.agencyCode(profile.userId()),
                truncate(name, 100),
                truncate(name, 60),
                truncate(name + " — Ride&Go", 150),
                "Agence principale Ride&Go de " + name,
                true, true, true, false,
                profile.phone(),
                profile.email());
        return client.createAgency(org, org, request)
                .mapNotNull(Envelope::data)
                .filter(agency -> agency.id() != null)
                .switchIfEmpty(Mono.error(new IllegalStateException("Réponse Kernel invalide (agence).")))
                .map(agency -> new AgencyRef(UUID.fromString(agency.id()), agency.governanceStatus()))
                .onErrorResume(WebClientResponseException.class, e -> isNotApproved(e)
                        ? Mono.error(new KernelApprovalPendingException(
                                "Votre organisation freelance doit être validée par Yowyob avant la création de "
                                        + "votre agence."))
                        : Mono.error(translate(e, "création de votre agence")));
    }

    // ─── Services et rôle du propriétaire ─────────────────────────────────────

    @Override
    public Mono<Void> ensureServices(UUID organizationId, List<String> serviceCodes) {
        String org = organizationId.toString();
        return client.services(org, org)
                .mapNotNull(Envelope::data)
                .map(services -> {
                    Set<String> active = new HashSet<>();
                    if (services.subscribedServices() != null) active.addAll(upper(services.subscribedServices()));
                    if (services.effectiveServices() != null) active.addAll(upper(services.effectiveServices()));
                    return active;
                })
                .defaultIfEmpty(Set.of())
                .flatMapMany(active -> Flux.fromIterable(serviceCodes)
                        .filter(code -> !active.contains(code.toUpperCase(Locale.ROOT))))
                .concatMap(code -> client.subscribe(org, org, new KernelOrganizationApiClient.SubscribeServiceRequest(code))
                        .doOnSuccess(r -> log.info("🔌 Organisation {} abonnée au service Kernel {}", org, code))
                        .onErrorResume(WebClientResponseException.class, e -> {
                            // un service refusé n'empêche pas les autres
                            log.warn("⚠️ Abonnement de l'organisation {} au service {} refusé : {} — {}", org, code,
                                    e.getStatusCode(), e.getResponseBodyAsString());
                            return Mono.empty();
                        }))
                .then();
    }

    @Override
    public Mono<Void> ensureOwnerRole(UUID userId, UUID organizationId, String roleCode) {
        String org = organizationId.toString();
        return findRole(org, roleCode)
                .switchIfEmpty(Mono.defer(() -> client.provisionDefaultRoles(org)
                        .then(findRole(org, roleCode))))
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        "Le rôle " + roleCode + " n'existe pas dans le catalogue de l'organisation.")))
                .flatMap(role -> client.assignRole(userId.toString(), org,
                        new KernelOrganizationApiClient.AssignRoleRequest(role.id(), "ORGANIZATION", org,
                                "ORGANIZATION")))
                .doOnSuccess(r -> log.info("🔑 {} attribué à {} sur son organisation {}", roleCode, userId, org))
                .onErrorResume(WebClientResponseException.class, e -> e.getStatusCode() == HttpStatus.CONFLICT
                        ? Mono.empty() // déjà attribué
                        : Mono.error(translate(e, "attribution du rôle " + roleCode)))
                .then();
    }

    private Mono<KernelOrganizationApiClient.Role> findRole(String organizationId, String roleCode) {
        return client.roles(organizationId)
                .flatMapIterable(env -> env == null || env.data() == null ? List.of() : env.data())
                .filter(role -> role.id() != null && (roleCode.equalsIgnoreCase(role.code())
                        || roleCode.equalsIgnoreCase(role.name())))
                .next();
    }

    // ─── Outils ───────────────────────────────────────────────────────────────

    /** 409 BUSINESS_ACTOR_NOT_APPROVED / ORGANIZATION_NOT_APPROVED... (doc Kernel, §6). */
    private static boolean isNotApproved(WebClientResponseException e) {
        String code = errorCode(e).toUpperCase(Locale.ROOT);
        return code.contains("NOT_APPROVED") || code.contains("PENDING");
    }

    private static RuntimeException translate(WebClientResponseException e, String step) {
        log.error("❌ Kernel — {} : {} — {}", step, e.getStatusCode(), e.getResponseBodyAsString());
        String message = kernelMessage(e);
        if (e.getStatusCode().is5xxServerError()) {
            return new IllegalStateException("Le Kernel Yowyob est momentanément indisponible (" + step + ").");
        }
        return new IllegalStateException("Kernel Yowyob, " + step + " : "
                + (message.isBlank() ? e.getStatusCode().toString() : message));
    }

    private static String errorCode(WebClientResponseException e) {
        return field(e, "errorCode");
    }

    private static String kernelMessage(WebClientResponseException e) {
        return field(e, "message");
    }

    private static String field(WebClientResponseException e, String name) {
        try {
            JsonNode node = JSON.readTree(e.getResponseBodyAsString());
            return node.path(name).asText("");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static List<String> upper(List<String> values) {
        return values.stream().filter(v -> v != null).map(v -> v.toUpperCase(Locale.ROOT)).toList();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
