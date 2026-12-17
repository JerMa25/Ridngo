package com.yowyob.rideandgo.infrastructure.adapters.inbound.rest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yowyob.rideandgo.application.service.KernelSpaceService;
import com.yowyob.rideandgo.application.service.UserService;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.Vehicle;
import com.yowyob.rideandgo.domain.ports.in.UserUseCases;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.BecomeDriverRequest;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.ChangePasswordRequest;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.DriverProfileResponse;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.FullDriverProfileResponse;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.UpdateUserProfileRequest;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.UserResponse;
import com.yowyob.rideandgo.infrastructure.mappers.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/users")
@Tag(name = "Users", description = "User management")
public class UserController {
    private final UserUseCases userUseCases;
    private final UserMapper userMapper;
    private final UserService userService;
    private final ObjectMapper objectMapper;
    private final KernelSpaceService kernelSpaceService;

    // --- GESTION ADMIN ---

    @GetMapping("/service/{serviceName}")
    @Operation(summary = "List all users of a service (Admin)", description = "Fetches users from remote Auth Service.")
    @PreAuthorize("hasAuthority('RIDE_AND_GO_ADMIN')")
    public Flux<UserResponse> getAllUsersByService(@PathVariable String serviceName) {
        return userUseCases.getAllRemoteUsersByService(serviceName)
                .map(this::mapToResponse);
    }

    // --- GESTION PROFIL (SELF) ---

    @GetMapping("/me")
    @Operation(summary = "Get my profile", description = "Retrieve the profile of the currently authenticated user based on JWT.")
    public Mono<UserResponse> getCurrentUser() {
        return getCurrentUserId()
                .flatMap(userUseCases::getMyProfile)
                .map(this::mapToResponse);
    }

    @PostMapping(value = "/me/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Change ma photo de profil (stockée dans le Kernel, file-core)")
    public Mono<UserResponse> updatePhoto(@RequestPart("file") FilePart file,
            org.springframework.http.server.reactive.ServerHttpRequest request) {
        if (file == null) {
            return Mono.error(new IllegalArgumentException("Aucune photo envoyée."));
        }
        java.net.URI uri = request.getURI();
        String base = uri.getScheme() + "://" + uri.getAuthority() + "/api/v1/users/photos/";
        return UploadValidator.check(file)
                .then(getCurrentUserId())
                .flatMap(userId -> userUseCases.updateProfilePhoto(userId, file, base))
                .map(this::mapToResponse);
    }

    @GetMapping("/photos/{fileId}")
    @Operation(summary = "Contenu d'une photo de profil (public, pour <img>)")
    public Mono<org.springframework.http.ResponseEntity<byte[]>> photo(@PathVariable String fileId) {
        return userUseCases.getProfilePhoto(fileId)
                .map(c -> org.springframework.http.ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(c.contentType()))
                        .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofDays(1)))
                        .body(c.bytes()))
                .defaultIfEmpty(org.springframework.http.ResponseEntity.notFound().build());
    }

    @PutMapping("/profile")
    @Operation(summary = "Update my profile")
    public Mono<UserResponse> updateProfile(@RequestBody UpdateUserProfileRequest request) {
        return getCurrentUserId()
                .flatMap(userId -> userUseCases.updateProfile(userId, request.firstName(), request.lastName(),
                        request.phone()))
                .map(this::mapToResponse);
    }

    @PutMapping("/password")
    @Operation(summary = "Change my password")
    public Mono<Void> changePassword(@RequestBody ChangePasswordRequest request) {
        return getCurrentUserId()
                .flatMap(userId -> userUseCases.changePassword(userId, request.currentPassword(),
                        request.newPassword()));
    }

    @PostMapping(value = "/driver", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Become Driver - Full Onboarding")
    public Mono<DriverProfileResponse> becomeDriver(
            @RequestPart("data") BecomeDriverRequest request, // ✅ Objet structuré
            @RequestPart(name = "registrationPhoto", required = false) FilePart registrationPhoto,
            @RequestPart(name = "serialPhoto", required = false) FilePart serialPhoto) {

        return UploadValidator.check(registrationPhoto).then(UploadValidator.check(serialPhoto))
                .then(getCurrentUserId())
                .flatMap(userId -> userService.upgradeToDriverComplete(
                        userId, request, registrationPhoto, serialPhoto));
    }

    /**
     * NOUVEAU : Route pour déclencher la vérification du statut Syndicat.
     */
    @PatchMapping("/verify-compliance")
    @Operation(summary = "Verify Syndicate Membership", description = "Checks with UGate if the driver is verified. If yes, completes the profile.")
    @PreAuthorize("hasAuthority('RIDE_AND_GO_DRIVER')")
    public Mono<DriverProfileResponse> verifyCompliance() {
        return getCurrentUserId()
                .flatMap(userUseCases::verifySyndicateStatus);
    }

    @GetMapping("/me/driver-profile")
    @Operation(summary = "Get Full Driver Profile", description = "Aggregates User, Driver, Wallet and Vehicle data.")
    @PreAuthorize("hasAuthority('RIDE_AND_GO_DRIVER')")
    public Mono<FullDriverProfileResponse> getFullDriverProfile() {
        return getCurrentUserId()
                .flatMap(userService::getMyFullDriverProfile);
    }

    // --- ESPACE YOWYOB (business actor + organisation freelance + agence Kernel) ---

    @GetMapping("/me/kernel-space")
    @Operation(summary = "État de mon espace Yowyob", description = "Business actor, organisation freelance et agence Kernel créés à ma première connexion.")
    public Mono<KernelSpaceResponse> getMyKernelSpace() {
        return getCurrentUserId()
                .flatMap(kernelSpaceService::getSpace)
                .map(KernelSpaceResponse::of);
    }

    @PostMapping("/me/kernel-space")
    @Operation(summary = "Finaliser mon espace Yowyob (chauffeur ou futur chauffeur)", description = "Relance, avec mon token, les étapes restantes (après une validation Yowyob par exemple). Rafraîchir ensuite la session pour obtenir les nouveaux droits.")
    public Mono<KernelSpaceResponse> retryMyKernelSpace() {
        return getCurrentUserId()
                .flatMap(kernelSpaceService::ensureSpace)
                .map(KernelSpaceResponse::of);
    }

    @PostMapping(value = "/me/kernel-organization", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Créer mon organisation (chauffeur ou passager qui devient chauffeur)", description = "Formulaire de création d'organisation du Kernel et pièces (identityDocument obligatoire ; businessRegistration, taxCard, statutes, otherDocument facultatifs). Envoyée au Kernel dès que le business actor est approuvé, puis validée par Yowyob.")
    public Mono<KernelSpaceResponse> createMyOrganization(
            @RequestPart("data") KernelOrganizationForm form,
            @RequestPart(name = "identityDocument", required = false) FilePart identityDocument,
            @RequestPart(name = "businessRegistration", required = false) FilePart businessRegistration,
            @RequestPart(name = "taxCard", required = false) FilePart taxCard,
            @RequestPart(name = "statutes", required = false) FilePart statutes,
            @RequestPart(name = "otherDocument", required = false) FilePart otherDocument) {
        record Part(FilePart file, String category, String label) {
        }
        List<Part> parts = java.util.stream.Stream.of(
                        new Part(identityDocument, "IDENTIFICATION", "Pièce d'identité du responsable"),
                        new Part(businessRegistration, "REGISTRE_COMMERCE", "Registre de commerce"),
                        new Part(taxCard, "CARTE_CONTRIBUABLE", "Carte de contribuable (NIU)"),
                        new Part(statutes, "STATUTS", "Statuts"),
                        new Part(otherDocument, "AUTRE", "Autre pièce"))
                .filter(part -> part.file() != null)
                .toList();
        return Flux.fromIterable(parts)
                .concatMap(part -> UploadValidator.check(part.file())
                        .then(org.springframework.core.io.buffer.DataBufferUtils.join(part.file().content()))
                        .map(buffer -> {
                            byte[] bytes = new byte[buffer.readableByteCount()];
                            buffer.read(bytes);
                            org.springframework.core.io.buffer.DataBufferUtils.release(buffer);
                            return new KernelSpaceService.DocumentUpload(part.category(), part.label(),
                                    part.file().filename(), bytes);
                        }))
                .collectList()
                .zipWith(getCurrentUserId())
                .flatMap(t -> kernelSpaceService.submitOrganization(t.getT2(), form.toRequest(), t.getT1()))
                .map(KernelSpaceResponse::of);
    }

    /** Champs de CreateOrganizationRequest du Kernel que le chauffeur remplit. */
    public record KernelOrganizationForm(String shortName, String longName, String description, String email,
            String phone, String businessRegistrationNumber, String taxNumber, String legalForm, String ceoName,
            Integer yearFounded, String websiteUrl, Boolean individualBusiness) {
        com.yowyob.rideandgo.domain.model.KernelOrganizationRequest toRequest() {
            return new com.yowyob.rideandgo.domain.model.KernelOrganizationRequest(shortName, longName, description,
                    email, phone, businessRegistrationNumber, taxNumber, legalForm, ceoName, yearFounded, websiteUrl,
                    !Boolean.FALSE.equals(individualBusiness), List.of());
        }
    }

    /** requestedOrganization : nom de l'organisation demandée par le chauffeur (null s'il ne l'a pas encore fait). */
    public record KernelSpaceResponse(String status, boolean ready, String message, UUID businessActorId,
            UUID organizationId, UUID agencyId, String requestedOrganization) {
        static KernelSpaceResponse of(KernelSpace space) {
            return new KernelSpaceResponse(space.status().name(), space.isReady(), space.explain(),
                    space.businessActorId(), space.organizationId(), space.agencyId(),
                    space.organizationRequest() == null ? null : space.organizationRequest().shortName());
        }
    }

    // --- LECTURE STANDARD ---

    @GetMapping("/{userId}")
    public Mono<UserResponse> getUserById(@PathVariable UUID userId) {
        return isSelfOrAdmin(userId).flatMap(allowed -> userUseCases.getUserById(userId).map(this::mapToResponse)
                .map(res -> {
                    if (!allowed) { // pas de fuite email/téléphone vers les autres utilisateurs
                        res.setEmail(null);
                        res.setTelephone(null);
                    }
                    return res;
                }));
    }

    @GetMapping("/drivers/{id}")
    @Operation(summary = "Get Driver Full Profile", description = "Aggregates User, Driver, Wallet and Vehicle data for a specific driver.")
    public Mono<FullDriverProfileResponse> getDriverById(@PathVariable UUID id) {
        return isSelfOrAdmin(id).flatMap(allowed -> userService.getFullDriverProfile(id).map(profile -> {
            if (!allowed) { // le passager garde le téléphone du chauffeur, pas son solde ni son email
                profile.setWallet(null);
                if (profile.getUser() != null) profile.getUser().setEmail(null);
            }
            return profile;
        }));
    }

    // --- HELPERS ---

    private Mono<Boolean> isSelfOrAdmin(UUID targetId) {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(auth -> targetId.toString().equals(auth.getName()) || auth.getAuthorities().stream()
                        .anyMatch(a -> "RIDE_AND_GO_ADMIN".equals(a.getAuthority())))
                .defaultIfEmpty(false);
    }

    private Mono<UUID> getCurrentUserId() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(auth -> UUID.fromString(auth.getName()));
    }

    private UserResponse mapToResponse(User user) {
        UserResponse response = userMapper.toResponse(user);
        if (user.roles() != null) {
            response.setRoles(user.roles().stream()
                    .map(com.yowyob.rideandgo.domain.model.Role::type)
                    .collect(Collectors.toList()));
        }
        return response;
    }
}