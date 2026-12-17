package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.domain.exception.KernelApprovalPendingException;
import com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException;
import com.yowyob.rideandgo.domain.model.KernelOrganizationRequest;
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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Espace Kernel des chauffeurs RidnGo. Un passager reste un simple utilisateur Yowyob : ni business actor, ni
 * organisation. Un chauffeur, lui, est un business actor propriétaire d'une organisation (ses véhicules y sont
 * rangés), dans le tenant par défaut du Kernel, avec son propre token — plus aucun compte de service.
 *
 * <ul>
 * <li>si le Kernel a donné une organisation par défaut au compte (portée par le jeton), elle est reprise ;</li>
 * <li>sinon RidnGo crée son business actor (POST /api/actors/onboarding, validé par la gouvernance Yowyob) et
 * lui demande de créer son organisation (NEEDS_ORGANIZATION) : le chauffeur remplit le formulaire et dépose ses
 * pièces dans RidnGo ({@link #submitOrganization}) ; la demande part au Kernel dès que son business actor est
 * approuvé, puis Yowyob valide l'organisation ;</li>
 * <li>une fois l'organisation validée : rôle de propriétaire, agence principale, services Kernel.</li>
 * </ul>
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
            organization = checkOrganization(start); // déjà retenue : c'est là que sont ses véhicules
        } else if (kernelOrganizationId != null) {
            log.info("🏢 Organisation par défaut du compte {} reprise : {}", profile.userId(), kernelOrganizationId);
            organization = repository.save(start.toBuilder().organizationId(kernelOrganizationId).build());
        } else {
            organization = ensureBusinessActor(start, profile)
                    .flatMap(actor -> sendRequestedOrganization(actor.space(), actor.governanceStatus()));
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

    /** Business actor du chauffeur (créé s'il n'existe pas), enregistré avec l'espace ; sans attendre sa validation. */
    private Mono<ActorStep> ensureBusinessActor(KernelSpace space, Profile profile) {
        return kernel.findMyBusinessActor()
                .switchIfEmpty(Mono.defer(() -> {
                    log.info("🧑‍💼 Création du business actor de {}", profile.userId());
                    return kernel.createBusinessActor(profile);
                }))
                .doOnNext(actor -> log.info("🧑‍💼 Business actor {} de {} : statut de gouvernance {}", actor.id(),
                        profile.userId(), actor.governanceStatus()))
                .flatMap(actor -> (actor.id().equals(space.businessActorId()) ? Mono.just(space)
                        : repository.save(space.toBuilder().businessActorId(actor.id()).build()))
                        .map(saved -> new ActorStep(saved, actor.governanceStatus())));
    }

    /**
     * Organisation demandée par le chauffeur : à remplir dans RidnGo s'il ne l'a pas encore fait, envoyée au
     * Kernel (avec ses pièces) dès que son business actor est approuvé.
     */
    private Mono<KernelSpace> sendRequestedOrganization(KernelSpace space, String actorStatus) {
        KernelOrganizationRequest request = space.organizationRequest();
        String status = normalized(actorStatus);
        if (request == null) {
            String note = PENDING_STATUSES.contains(status)
                    ? "Votre profil business attend aussi la validation de Yowyob."
                    : null;
            return Mono.error(new Halt(space.toBuilder().status(KernelSpaceStatus.NEEDS_ORGANIZATION)
                    .statusMessage(note).build()));
        }
        if (PENDING_STATUSES.contains(status)) {
            return Mono.error(new Halt(space.toBuilder().status(KernelSpaceStatus.PENDING_APPROVAL)
                    .statusMessage("Votre profil business attend la validation de Yowyob : votre organisation « "
                            + request.shortName() + " » lui sera envoyée dès sa validation.").build()));
        }
        String code = KernelSpaceCodes.organizationCode(space.userId());
        return gate(space, actorStatus, "Votre profil business Yowyob")
                .flatMap(ok -> kernel.findMyOrganizations()
                        .filter(org -> code.equalsIgnoreCase(org.code())) // déjà envoyée (relance) : pas de doublon
                        .next()
                        .switchIfEmpty(Mono.defer(() -> {
                            log.info("🏢 Envoi au Kernel de l'organisation « {} » de {}", request.shortName(),
                                    space.userId());
                            return kernel.createOrganization(space.businessActorId(), space.userId(), request)
                                    .flatMap(org -> attachDocuments("ORGANIZATION", org.id(), request.documents())
                                            .thenReturn(org));
                        })))
                .flatMap(org -> repository.save(space.toBuilder().organizationId(org.id()).build())
                        .flatMap(saved -> gate(saved, org.governanceStatus(), "Votre organisation")));
    }

    /** Organisation déjà retenue : on relit sa validation (tant qu'elle attend, rien d'autre ne se fait). */
    private Mono<KernelSpace> checkOrganization(KernelSpace space) {
        return kernel.findMyOrganizations()
                .filter(org -> space.organizationId().equals(org.id()))
                .next()
                // organisation par défaut d'un autre propriétaire : la suite dira si elle est utilisable
                .flatMap(org -> gate(space, org.governanceStatus(), "Votre organisation"))
                .defaultIfEmpty(space);
    }

    /** Une pièce non rattachée reste au Kernel (déposée) : elle n'empêche pas la suite. */
    private Mono<Void> attachDocuments(String targetType, UUID targetId,
            List<KernelOrganizationRequest.Document> documents) {
        return Flux.fromIterable(documents)
                .concatMap(document -> kernel.attachDocument(targetType, targetId, document)
                        .onErrorResume(e -> {
                            log.warn("⚠️ Pièce {} non rattachée à {} {} : {}", document.category(), targetType,
                                    targetId, e.getMessage());
                            return Mono.empty();
                        }))
                .then();
    }

    // ─── Formulaire d'organisation du chauffeur ────────────────────────────────

    /** Pièce envoyée par le formulaire, avant son dépôt au Kernel. */
    public record DocumentUpload(String category, String label, String filename, byte[] content) {
    }

    /**
     * Le chauffeur crée son organisation depuis RidnGo : son business actor est créé s'il n'existe pas, ses pièces
     * sont déposées au Kernel (et rattachées à son business actor), puis la demande est gardée et envoyée au
     * Kernel dès que possible (tout de suite si son business actor est déjà approuvé).
     */
    public Mono<KernelSpace> submitOrganization(UUID userId, KernelOrganizationRequest form,
            List<DocumentUpload> uploads) {
        return validate(form, uploads)
                .then(getSpace(userId))
                .flatMap(space -> {
                    if (space.organizationId() != null) {
                        return Mono.error(new IllegalStateException("Votre organisation Yowyob existe déjà."));
                    }
                    return profileOf(userId).flatMap(profile -> ensureBusinessActor(space, profile));
                })
                .flatMap(actor -> Flux.fromIterable(uploads)
                        .concatMap(upload -> kernel.uploadDocument(upload.content(), upload.filename(),
                                        upload.category())
                                .map(fileId -> new KernelOrganizationRequest.Document(fileId, upload.category(),
                                        upload.label())))
                        .collectList()
                        .flatMap(documents -> attachDocuments("BUSINESS_ACTOR", actor.space().businessActorId(),
                                documents).thenReturn(documents))
                        .flatMap(documents -> repository.save(actor.space().toBuilder()
                                .organizationRequest(form.withDocuments(documents))
                                .status(KernelSpaceStatus.PENDING_APPROVAL)
                                .statusMessage(null)
                                .build())))
                .doOnSuccess(space -> log.info("📝 Organisation « {} » demandée par {} ({} pièce(s))",
                        form.shortName(), userId, uploads.size()))
                .then(Mono.defer(() -> ensureSpace(userId)));
    }

    private static Mono<Void> validate(KernelOrganizationRequest form, List<DocumentUpload> uploads) {
        if (form == null || isBlank(form.shortName()) || isBlank(form.longName())) {
            return Mono.error(new IllegalArgumentException("Nom court et nom complet de l'organisation obligatoires."));
        }
        if (uploads.stream().noneMatch(u -> "IDENTIFICATION".equals(u.category()))) {
            return Mono.error(new IllegalArgumentException(
                    "Pièce d'identité du responsable obligatoire (CNI ou passeport)."));
        }
        if (uploads.stream().anyMatch(u -> !KernelOrganizationRequest.CATEGORIES.contains(u.category()))) {
            return Mono.error(new IllegalArgumentException("Catégorie de pièce inconnue."));
        }
        return Mono.empty();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalized(String status) {
        return status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    }

    private record ActorStep(KernelSpace space, String governanceStatus) {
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
        String status = normalized(governanceStatus);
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
