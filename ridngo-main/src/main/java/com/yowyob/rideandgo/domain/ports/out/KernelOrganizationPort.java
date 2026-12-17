package com.yowyob.rideandgo.domain.ports.out;

import com.yowyob.rideandgo.domain.model.KernelOrganizationRequest;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * Espace Kernel d'un utilisateur (organisation par défaut du compte, ou business actor + organisation freelance,
 * et agence), lu ou créé avec SON token : chaque appel s'exécute dans le contexte de sécurité de l'utilisateur concerné, jamais avec un
 * compte de service. Une étape que la gouvernance Kernel bloque lève KernelApprovalPendingException.
 */
public interface KernelOrganizationPort {

    Mono<BusinessActorRef> findMyBusinessActor();

    Mono<BusinessActorRef> createBusinessActor(Profile profile);

    Flux<OrganizationRef> findMyOrganizations();

    /** POST /api/organizations avec le formulaire rempli par le chauffeur ; code stable dérivé de userId. */
    Mono<OrganizationRef> createOrganization(UUID businessActorId, UUID userId, KernelOrganizationRequest request);

    /** POST /api/files : dépôt d'une pièce (documentType = catégorie) ; rend l'identifiant du fichier. */
    Mono<String> uploadDocument(byte[] content, String filename, String category);

    /** POST /api/document-hub/links : rattache une pièce déposée à sa cible (BUSINESS_ACTOR, ORGANIZATION). */
    Mono<Void> attachDocument(String targetType, UUID targetId, KernelOrganizationRequest.Document document);

    Flux<AgencyRef> findAgencies(UUID organizationId);

    Mono<AgencyRef> createAgency(UUID organizationId, Profile profile);

    /** Abonne l'organisation aux services Kernel utilisés par RidnGo (ressources, notifications...). */
    Mono<Void> ensureServices(UUID organizationId, List<String> serviceCodes);

    /** Rôles par défaut de l'organisation + rôle d'administrateur de l'organisation pour son propriétaire. */
    Mono<Void> ensureOwnerRole(UUID userId, UUID organizationId, String roleCode);

    record Profile(UUID userId, String username, String firstName, String lastName, String email, String phone) {
        public String displayName() {
            String full = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
            return full.isEmpty() ? username : full;
        }
    }

    record BusinessActorRef(UUID id, String governanceStatus) {
    }

    record OrganizationRef(UUID id, String code, Boolean individualBusiness, String governanceStatus) {
    }

    /** headquarter / active : pour retenir l'agence principale d'une organisation qui en a plusieurs. */
    record AgencyRef(UUID id, String governanceStatus, boolean headquarter, boolean active) {
        public AgencyRef(UUID id, String governanceStatus) {
            this(id, governanceStatus, false, true);
        }
    }
}
