package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.domain.exception.KernelApprovalPendingException;
import com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.KernelSpaceCodes;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort.AgencyRef;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort.Profile;
import com.yowyob.rideandgo.domain.ports.out.KernelSpaceRepositoryPort;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Espace Kernel de chaque utilisateur RidnGo (passager comme chauffeur) : une organisation et son agence dans
 * le tenant par défaut du Kernel, gardées en base pour que chaque appel Kernel fait pour lui porte son
 * organisation (ressources, véhicules, notifications). Tout se fait avec le token de l'utilisateur lui-même —
 * plus aucun compte de service.
 *
 * À la première connexion YowAuth :
 * <ul>
 * <li>si le Kernel a donné une organisation par défaut au compte (portée par le jeton), elle est reprise, avec
 * son agence (celle du jeton, sinon l'agence principale de l'organisation, créée si elle n'existe pas) ;</li>
 * <li>sinon RidnGo crée pour lui un business actor individuel, une organisation freelance et son agence.</li>
 * </ul>
 * L'organisation retenue reste ensuite celle de l'utilisateur dans RidnGo (ses véhicules y sont rangés).
 * Si la gouvernance Kernel retient une étape, l'état est gardé (PENDING_APPROVAL) et repris à la connexion
 * suivante. Chaque étape retrouve d'abord ce qui existe déjà : relancer ne crée pas de doublon.
 *
 * Doit s'exécuter dans le contexte de sécurité de l'utilisateur (SessionContextPort.runAs à la connexion,
 * ou une requête authentifiée).
 */
@Slf4j
@Service
public class KernelSpaceService {

    private static final Set<String> PENDING_STATUSES = Set.of(
            "PENDING", "PENDING_REVIEW", "PENDING_APPROVAL", "SUBMITTED", "IN_REVIEW", "UNDER_REVIEW", "DRAFT",
            "REQUESTED");
    private static final Set<String> REFUSED_STATUSES = Set.of("REJECTED", "SUSPENDED", "BLOCKED", "REVOKED");

    private final KernelSpaceRepositoryPort repository;
    private final KernelOrganizationPort kernel;
    private final UserRepositoryPort userRepository;
    private final List<String> serviceCodes;
    private final String ownerRoleCode;

    // Deux connexions simultanées du même utilisateur ne lancent qu'une création (sinon deux organisations).
    private final Map<UUID, Mono<KernelSpace>> inFlight = new ConcurrentHashMap<>();

    public KernelSpaceService(KernelSpaceRepositoryPort repository,
            KernelOrganizationPort kernel,
            UserRepositoryPort userRepository,
            @Value("${application.kernel.space.services:RESOURCE,NOTIFICATION}") List<String> serviceCodes,
            @Value("${application.kernel.space.owner-role-code:ORGANIZATION_ADMIN}") String ownerRoleCode) {
        this.repository = repository;
        this.kernel = kernel;
        this.userRepository = userRepository;
        this.serviceCodes = serviceCodes.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.ownerRoleCode = ownerRoleCode;
    }

    public Mono<KernelSpace> getSpace(UUID userId) {
        return repository.findByUserId(userId).defaultIfEmpty(KernelSpace.notStarted(userId));
    }

    /**
     * Crée ou complète l'espace de l'utilisateur. Ne lève pas d'erreur pour un refus Kernel : le résultat
     * porte le statut (PENDING_APPROVAL, ERROR...) et un message lisible.
     */
    public Mono<KernelSpace> ensureSpace(UUID userId) {
        return ensureSpace(userId, null, null);
    }

    /**
     * Idem, en reprenant l'organisation (et l'agence) que le Kernel a donnée au compte, portées par son jeton :
     * kernelOrganizationId null = le compte n'en a pas, RidnGo crée son organisation freelance.
     */
    public Mono<KernelSpace> ensureSpace(UUID userId, UUID kernelOrganizationId, UUID kernelAgencyId) {
        return inFlight.computeIfAbsent(userId, id -> getSpace(id)
                .flatMap(current -> current.isReady() ? Mono.just(current)
                        : profileOf(id).flatMap(profile -> provision(current, profile, kernelOrganizationId,
                                kernelAgencyId)))
                .doFinally(signal -> inFlight.remove(id))
                .cache());
    }

    /** Espace prêt, sinon tentative de le compléter ; erreur lisible s'il ne l'est toujours pas. */
    public Mono<KernelSpace> requireReadySpace(UUID userId) {
        return getSpace(userId)
                .flatMap(space -> space.isReady() ? Mono.just(space) : ensureSpace(userId))
                .flatMap(space -> space.isReady() ? Mono.just(space)
                        : Mono.error(new KernelSpaceNotReadyException(space.explain())));
    }

    // ─── Étapes ───────────────────────────────────────────────────────────────

    private Mono<KernelSpace> provision(KernelSpace current, Profile profile, UUID kernelOrganizationId,
            UUID kernelAgencyId) {
        KernelSpace start = current.toBuilder().statusMessage(null).build();
        log.info("🏗️ Espace Kernel de {} : reprise à partir de {}", profile.userId(), current.status());
        Mono<KernelSpace> organization;
        if (start.organizationId() != null) {
            organization = Mono.just(start); // organisation déjà retenue : c'est là que sont ses véhicules
        } else if (kernelOrganizationId != null) {
            log.info("🏢 Organisation par défaut du compte {} reprise : {}", profile.userId(), kernelOrganizationId);
            organization = repository.save(start.toBuilder().organizationId(kernelOrganizationId).build());
        } else {
            organization = ensureBusinessActor(start, profile).flatMap(space -> ensureOrganization(space, profile));
        }
        return organization
                .flatMap(this::ensureOwnerRole)
                .flatMap(space -> ensureAgency(space, profile,
                        space.organizationId().equals(kernelOrganizationId) ? kernelAgencyId : null))
                .flatMap(this::ensureServices)
                .flatMap(space -> repository.save(space.toBuilder()
                        .status(KernelSpaceStatus.READY).statusMessage(null).build()))
                .doOnSuccess(space -> log.info("✅ Espace Kernel prêt pour {} : organisation {}, agence {}",
                        space.userId(), space.organizationId(), space.agencyId()))
                .onErrorResume(Halt.class, halt -> repository.save(halt.space))
                .onErrorResume(KernelApprovalPendingException.class,
                        e -> markLatest(start, KernelSpaceStatus.PENDING_APPROVAL, e.getMessage()))
                .onErrorResume(e -> {
                    log.error("❌ Espace Kernel de {} non finalisé : {}", profile.userId(), e.getMessage());
                    return markLatest(start, KernelSpaceStatus.ERROR, e.getMessage());
                });
    }

    private Mono<KernelSpace> ensureBusinessActor(KernelSpace space, Profile profile) {
        return kernel.findMyBusinessActor()
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("🧑‍💼 Création du business actor individuel de {}", profile.userId());
                    return kernel.createBusinessActor(profile);
                }))
                .doOnNext(actor -> log.info("🧑‍💼 Business actor {} de {} : statut de gouvernance {}", actor.id(),
                        profile.userId(), actor.governanceStatus()))
                .flatMap(actor -> repository.save(space.toBuilder().businessActorId(actor.id()).build())
                        .flatMap(saved -> gate(saved, actor.governanceStatus(), "Votre profil business Yowyob")));
    }

    private Mono<KernelSpace> ensureOrganization(KernelSpace space, Profile profile) {
        String code = KernelSpaceCodes.organizationCode(profile.userId());
        return kernel.findMyOrganizations()
                // on ne reprend que l'organisation freelance RidnGo de l'utilisateur, pas ses autres organisations
                .filter(org -> space.organizationId() != null ? space.organizationId().equals(org.id())
                        : code.equalsIgnoreCase(org.code()))
                .next()
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("🏢 Création de l'organisation freelance de {}", profile.userId());
                    return kernel.createOrganization(space.businessActorId(), profile);
                }))
                .flatMap(org -> repository.save(space.toBuilder().organizationId(org.id()).build())
                        .flatMap(saved -> gate(saved, org.governanceStatus(), "Votre organisation freelance")));
    }

    /** Sans ce rôle, le propriétaire n'a pas les droits d'organisation (ressources...) : non bloquant. */
    private Mono<KernelSpace> ensureOwnerRole(KernelSpace space) {
        return kernel.ensureOwnerRole(space.userId(), space.organizationId(), ownerRoleCode)
                .onErrorResume(e -> {
                    log.warn("⚠️ Rôle {} non attribué à {} sur son organisation {} : {}", ownerRoleCode,
                            space.userId(), space.organizationId(), e.getMessage());
                    return Mono.empty();
                })
                .thenReturn(space);
    }

    /**
     * Agence de l'espace parmi celles de l'organisation : celle déjà retenue, sinon celle du jeton Kernel, sinon
     * l'agence principale (siège, active) ; créée seulement si l'organisation n'en a aucune.
     */
    private Mono<KernelSpace> ensureAgency(KernelSpace space, Profile profile, UUID kernelAgencyId) {
        UUID wanted = space.agencyId() != null ? space.agencyId() : kernelAgencyId;
        return kernel.findAgencies(space.organizationId())
                .sort(Comparator.comparing((AgencyRef agency) -> !agency.id().equals(wanted))
                        .thenComparing(agency -> !agency.headquarter())
                        .thenComparing(agency -> !agency.active()))
                .next()
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("🏬 Création de l'agence de {} (organisation {})", profile.userId(),
                            space.organizationId());
                    return kernel.createAgency(space.organizationId(), profile);
                }))
                .flatMap(agency -> repository.save(space.toBuilder().agencyId(agency.id()).build())
                        .flatMap(saved -> gate(saved, agency.governanceStatus(), "Votre agence")));
    }

    /** Un service non souscrit se voit au premier appel concerné (log Kernel explicite) : non bloquant. */
    private Mono<KernelSpace> ensureServices(KernelSpace space) {
        if (serviceCodes.isEmpty()) {
            return Mono.just(space);
        }
        return kernel.ensureServices(space.organizationId(), serviceCodes)
                .onErrorResume(e -> {
                    log.warn("⚠️ Services {} non souscrits pour l'organisation {} : {}", serviceCodes,
                            space.organizationId(), e.getMessage());
                    return Mono.empty();
                })
                .thenReturn(space);
    }

    // ─── Outils ───────────────────────────────────────────────────────────────

    /** Arrête la création si la gouvernance Kernel n'a pas (encore) validé l'élément. */
    private Mono<KernelSpace> gate(KernelSpace space, String governanceStatus, String label) {
        String status = governanceStatus == null ? "" : governanceStatus.trim().toUpperCase(Locale.ROOT);
        if (REFUSED_STATUSES.contains(status)) {
            return Mono.error(new Halt(space.toBuilder().status(KernelSpaceStatus.ERROR)
                    .statusMessage(label + " a été refusé(e) par Yowyob (" + status + ").").build()));
        }
        if (PENDING_STATUSES.contains(status)) {
            return Mono.error(new Halt(space.toBuilder().status(KernelSpaceStatus.PENDING_APPROVAL)
                    .statusMessage(label + " attend la validation de Yowyob.").build()));
        }
        return Mono.just(space);
    }

    /** Statut posé sur la dernière version enregistrée (elle garde les identifiants déjà obtenus). */
    private Mono<KernelSpace> markLatest(KernelSpace fallback, KernelSpaceStatus status, String message) {
        return repository.findByUserId(fallback.userId())
                .defaultIfEmpty(fallback)
                .flatMap(latest -> repository.save(latest.toBuilder().status(status).statusMessage(message).build()));
    }

    private Mono<Profile> profileOf(UUID userId) {
        return userRepository.findUserById(userId)
                .map(this::profile)
                .defaultIfEmpty(new Profile(userId, userId.toString(), null, null, null, null));
    }

    private Profile profile(User user) {
        return new Profile(user.id(), user.name(), user.firstName(), user.lastName(), user.email(), user.telephone());
    }

    /** Fin anticipée (validation en attente, refus) avec l'état à enregistrer ; sans trace de pile. */
    private static final class Halt extends RuntimeException {
        private final transient KernelSpace space;

        private Halt(KernelSpace space) {
            super(space.statusMessage(), null, false, false);
            this.space = space;
        }
    }
}
