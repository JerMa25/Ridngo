package com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Espace Kernel de l'utilisateur connecté (schémas du Swagger kernel-core, /v3/api-docs) : business actor,
 * organisations, agences, services d'organisation et rôles. Toujours appelé avec le Bearer de l'utilisateur
 * (WebClientConfig.addBearerToken) ; X-Organization-Id est passé explicitement là où la route est scopée.
 */
@HttpExchange("/api")
public interface KernelOrganizationApiClient {

    // ─── Business actor ───────────────────────────────────────────────────────

    @GetExchange("/actors/me")
    Mono<Envelope<BusinessActor>> myBusinessActor();

    @PostExchange("/actors/onboarding")
    Mono<Envelope<BusinessActor>> onboardBusinessActor(@RequestBody BusinessActorRequest request);

    // ─── Organisations ────────────────────────────────────────────────────────

    @GetExchange("/organizations/my")
    Mono<Envelope<List<Organization>>> myOrganizations();

    @PostExchange("/organizations")
    Mono<Envelope<Organization>> createOrganization(@RequestBody OrganizationRequest request);

    // ─── Pièces (file-core, document-hub) ─────────────────────────────────────

    @PostExchange("/files")
    Mono<Envelope<StoredFile>> uploadFile(
            @org.springframework.web.bind.annotation.RequestPart("file") org.springframework.core.io.Resource file,
            @org.springframework.web.bind.annotation.RequestParam("documentType") String documentType,
            @org.springframework.web.bind.annotation.RequestParam("public") boolean isPublic);

    @PostExchange("/document-hub/links")
    Mono<Envelope<JsonNode>> attachDocument(@RequestBody AttachDocumentRequest request);

    // ─── Agences ──────────────────────────────────────────────────────────────

    @GetExchange("/organizations/{organizationId}/agencies")
    Mono<Envelope<List<Agency>>> agencies(@PathVariable String organizationId,
            @RequestHeader("X-Organization-Id") String organizationHeader);

    @PostExchange("/organizations/{organizationId}/agencies")
    Mono<Envelope<Agency>> createAgency(@PathVariable String organizationId,
            @RequestHeader("X-Organization-Id") String organizationHeader,
            @RequestBody AgencyRequest request);

    // ─── Services de l'organisation ───────────────────────────────────────────

    @GetExchange("/organizations/{organizationId}/services")
    Mono<Envelope<OrganizationServices>> services(@PathVariable String organizationId,
            @RequestHeader("X-Organization-Id") String organizationHeader);

    @PostExchange("/organizations/{organizationId}/services")
    Mono<Envelope<OrganizationServices>> subscribe(@PathVariable String organizationId,
            @RequestHeader("X-Organization-Id") String organizationHeader,
            @RequestBody SubscribeServiceRequest request);

    // ─── Rôles de l'organisation (propriétaire = ORGANIZATION_ADMIN) ──────────

    @PostExchange("/administration/roles/defaults")
    Mono<Envelope<List<Role>>> provisionDefaultRoles(@RequestHeader("X-Organization-Id") String organizationHeader);

    @GetExchange("/administration/roles")
    Mono<Envelope<List<Role>>> roles(@RequestHeader("X-Organization-Id") String organizationHeader);

    @PostExchange("/administration/users/{userId}/roles")
    Mono<Envelope<JsonNode>> assignRole(@PathVariable String userId,
            @RequestHeader("X-Organization-Id") String organizationHeader,
            @RequestBody AssignRoleRequest request);

    // =========================================================================
    // DTOs
    // =========================================================================

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope<T>(boolean success, T data, String message, String errorCode) {
    }

    /** BusinessActorRequest : seul "name" est obligatoire. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BusinessActorRequest(String code, Boolean isIndividual, Boolean isAvailable, Boolean isVerified,
            Boolean isActive, String type, String role, String name, String contactPhone, String biography) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BusinessActor(String id, String tenantId, String actorId, String governanceStatus, String code,
            Boolean isIndividual, String name) {
    }

    /** CreateOrganizationRequest : businessActorId, code, service, shortName et longName obligatoires. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrganizationRequest(String businessActorId, String code, String service, Boolean isIndividualBusiness,
            String email, String shortName, String longName, String description, String legalForm,
            Boolean isActive, String businessRegistrationNumber, String taxNumber, String ceoName,
            Integer yearFounded, String websiteUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StoredFile(String id, String status) {
    }

    /** AttachDocumentRequest : targetType, targetId, fileId et documentCategory obligatoires. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AttachDocumentRequest(String targetType, String targetId, String fileId, String documentCategory,
            String label) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Organization(String id, String tenantId, String businessActorId, String governanceStatus, String code,
            String service, Boolean isIndividualBusiness, String shortName, String longName, String status) {
    }

    /** CreateAgencyRequest : code et name obligatoires. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AgencyRequest(String code, String name, String shortName, String longName, String description,
            Boolean active, Boolean isHeadquarter, Boolean isIndividualBusiness, Boolean isPublic, String phone,
            String email) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Agency(String id, String tenantId, String organizationId, String governanceStatus, String code,
            String name, Boolean active, Boolean isHeadquarter) {
    }

    record SubscribeServiceRequest(String serviceCode) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrganizationServices(String organizationId, List<String> subscribedServices,
            List<String> effectiveServices, List<JsonNode> dependencyIssues) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Role(String id, String tenantId, String code, String name, String scopeType) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AssignRoleRequest(String roleId, String scopeType, String scopeId, String scope) {
    }
}
