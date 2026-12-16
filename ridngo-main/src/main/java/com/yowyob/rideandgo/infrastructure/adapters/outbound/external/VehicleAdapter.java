package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.Vehicle;
import com.yowyob.rideandgo.domain.ports.out.KernelSpaceRepositoryPort;
import com.yowyob.rideandgo.domain.ports.out.VehicleRepositoryPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.VehicleApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;

/**
 * Les véhicules sont désormais des "resources" génériques du Kernel Core
 * (module
 * administration/ressources), rattachées à l'organisation freelance et à l'agence
 * du chauffeur (son espace Kernel, table kernel_spaces), créées avec SON token.
 * Le Kernel ne connaît que les champs identitaires génériques (nom, catégorie,
 * numéro
 * de série, géoloc, adresse réseau) — tous les attributs métier spécifiques
 * véhicule
 * (climatisation, wifi, kilométrage, photos, capacités...) N'EXISTENT PAS côté
 * Kernel.
 * Ils sont donc conservés intégralement dans le cache Redis local, indexé par
 * l'ID de
 * la ressource Kernel (un seul identifiant pour les deux mondes).
 *
 * ATTENTION durabilité : si le cache Redis est vidé, ces attributs enrichis
 * sont perdus
 * (seuls les champs génériques survivent, récupérables via GET
 * /api/resources/{id}).
 * Acceptable pour la phase de test actuelle ; à migrer vers une table Postgres
 * dédiée
 * si une durabilité plus forte est nécessaire plus tard.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VehicleAdapter implements VehicleRepositoryPort {

        private static final String RESOURCE_CODE = "VOITURE";
        private static final String REDIS_KEY_PREFIX = "vehicle:";
        private static final Duration CACHE_TTL = Duration.ofDays(365); // pas d'expiration métier réelle, juste une
                                                                        // borne

        private final VehicleApiClient client;
        private final com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.AuthApiClient authApiClient;
        private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
        private final ReactiveRedisTemplate<String, Object> redisTemplate;
        private final KernelSpaceRepositoryPort kernelSpaceRepository;

        @Override
        public Mono<Vehicle> createVehicle(Vehicle domain) {
                log.info("🚗 [Kernel Resource] Création véhicule (resource) : {}", domain.registrationNumber());

                return currentSpace().flatMap(space -> createInSpace(domain, space));
        }

        private Mono<Vehicle> createInSpace(Vehicle domain, KernelSpace space) {
                VehicleApiClient.KernelResourceRequest request = toResourceRequest(domain, space);

                return client.createResource(request)
                                .mapNotNull(VehicleApiClient.KernelResourceEnvelope::data)
                                .switchIfEmpty(Mono.error(new IllegalStateException(
                                                "Réponse Kernel invalide lors de la création de la ressource véhicule.")))
                                .map(res -> mergeResourceIntoVehicle(res, domain))
                                .flatMap(vehicle -> assignToCurrentActor(vehicle.id()).thenReturn(vehicle))
                                .flatMap(vehicle -> cacheVehicle(vehicle).thenReturn(vehicle))
                                .doOnSuccess(v -> log.info("✅ Véhicule/ressource créé avec l'ID : {}", v.id()))
                                .doOnError(WebClientResponseException.class,
                                                e -> log.error("❌ Erreur Kernel resources (create) : {} — {}",
                                                                e.getStatusCode(), e.getResponseBodyAsString()))
                                .onErrorResume(e -> e instanceof WebClientResponseException w
                                                && w.getStatusCode() == org.springframework.http.HttpStatus.CONFLICT,
                                                e -> reuseExistingResource(space, request.resourceCode(), domain));
        }

        /**
         * 409 : la ressource de cette immatriculation existe déjà (ex. un onboarding interrompu après sa
         * création). On la réutilise si elle est libre ou déjà affectée au chauffeur connecté ; sinon elle
         * appartient à un autre chauffeur et on refuse.
         */
        private Mono<Vehicle> reuseExistingResource(KernelSpace space, String resourceCode, Vehicle domain) {
                return client.listResources(space.organizationId().toString(), space.agencyId().toString())
                                .flatMapIterable(env -> env == null || env.data() == null ? java.util.List.of() : env.data())
                                .filter(r -> resourceCode.equals(r.resourceCode()))
                                .next()
                                .switchIfEmpty(Mono.error(new IllegalStateException(
                                                "Un véhicule avec cette immatriculation existe déjà.")))
                                .flatMap(res -> Mono.zip(currentActorId().defaultIfEmpty(""),
                                                client.getAssignments(res.id())
                                                                .map(env -> env == null || env.data() == null
                                                                                ? java.util.List.<VehicleApiClient.KernelAssignment>of()
                                                                                : env.data().stream().filter(a -> a.unassignedAt() == null).toList()))
                                                .flatMap(t -> {
                                                        var active = t.getT2();
                                                        if (active.stream().anyMatch(a -> !t.getT1().equals(a.assigneeId()))) {
                                                                return Mono.error(new IllegalStateException(
                                                                                "Ce véhicule est déjà enregistré par un autre chauffeur."));
                                                        }
                                                        Vehicle v = mergeResourceIntoVehicle(res, domain);
                                                        Mono<Void> assign = active.isEmpty() ? assignToCurrentActor(v.id()) : Mono.empty();
                                                        log.info("♻️ Ressource véhicule existante réutilisée : {}", v.id());
                                                        return assign.then(cacheVehicle(v)).thenReturn(v);
                                                }));
        }

        @Override
        public Mono<Vehicle> getVehicleById(UUID vehicleId) {
                if (vehicleId == null) {
                        log.warn("⚠️ Tentative de récupération d'un véhicule avec un ID NULL");
                        return Mono.empty();
                }

                return getCachedVehicle(vehicleId)
                                .switchIfEmpty(Mono.defer(() -> {
                                        log.warn("⚠️ Véhicule {} absent du cache Redis — repli sur le Kernel (attributs enrichis perdus).",
                                                        vehicleId);
                                        return client.getResourceById(vehicleId.toString())
                                                        .mapNotNull(VehicleApiClient.KernelResourceEnvelope::data)
                                                        .map(res -> mergeResourceIntoVehicle(res,
                                                                        emptyVehicleTemplate(vehicleId)));
                                }))
                                .doOnError(e -> log.error("❌ Échec de récupération du véhicule {} : {}", vehicleId,
                                                e.getMessage()));
        }

        @Override
        public Mono<Vehicle> patchVehicle(UUID vehicleId, Vehicle partial) {
                log.info("🔧 [Kernel Resource] Mise à jour véhicule {}", vehicleId);

                return Mono.zip(currentSpace(), getCachedVehicle(vehicleId)
                                .switchIfEmpty(Mono.just(emptyVehicleTemplate(vehicleId)))
                                .map(existing -> mergePartial(existing, partial)))
                                .flatMap(tuple -> {
                                        Vehicle merged = tuple.getT2();
                                        VehicleApiClient.KernelResourceRequest request = toResourceRequest(merged,
                                                        tuple.getT1());
                                        return client.patchResource(vehicleId.toString(), request)
                                                        .mapNotNull(VehicleApiClient.KernelResourceEnvelope::data)
                                                        .map(res -> mergeResourceIntoVehicle(res, merged))
                                                        .flatMap(vehicle -> cacheVehicle(vehicle).thenReturn(vehicle));
                                });
        }

        // --- Documents / images : pas de champ correspondant côté Kernel resources.
        // Le front doit uploader le fichier ailleurs (ex. /api/files, non branché ici
        // faute de
        // contrat confirmé) et nous transmettre l'URL résultante — pour l'instant on se
        // contente
        // de journaliser et de renvoyer le véhicule tel quel, sans casser la chaîne
        // d'appel. ---

        @Override
        public Mono<Vehicle> uploadRegistrationDocument(UUID vehicleId, FilePart file) {
                log.warn("⚠️ uploadRegistrationDocument({}) : pas encore branché sur le Kernel (contrat /api/files non confirmé).",
                                vehicleId);
                return getCachedVehicle(vehicleId).switchIfEmpty(Mono.just(emptyVehicleTemplate(vehicleId)));
        }

        @Override
        public Mono<Vehicle> uploadSerialDocument(UUID vehicleId, FilePart file) {
                log.warn("⚠️ uploadSerialDocument({}) : pas encore branché sur le Kernel (contrat /api/files non confirmé).",
                                vehicleId);
                return getCachedVehicle(vehicleId).switchIfEmpty(Mono.just(emptyVehicleTemplate(vehicleId)));
        }

        @Override
        public Mono<String> uploadVehicleImage(UUID vehicleId, FilePart file) {
                log.warn("⚠️ uploadVehicleImage({}) : pas encore branché sur le Kernel (contrat /api/files non confirmé).",
                                vehicleId);
                return Mono.empty();
        }

        @Override
        public Flux<String> getVehicleImages(UUID vehicleId) {
                return getCachedVehicle(vehicleId)
                                .flatMapMany(v -> v.illustrationImages() != null
                                                ? Flux.fromIterable(v.illustrationImages())
                                                : Flux.empty());
        }

        @Override
        public Mono<Void> cacheVehicle(Vehicle vehicle) {
                // Stocké en texte JSON : le default typing Redis (NON_FINAL) n'écrit pas le type d'un record
                // (classe finale) et sa relecture échouait systématiquement ("Unexpected token START_OBJECT").
                return Mono.fromCallable(() -> objectMapper.writeValueAsString(vehicle))
                                .flatMap(json -> redisTemplate.opsForValue().set(REDIS_KEY_PREFIX + vehicle.id(), json, CACHE_TTL))
                                .then();
        }

        // --- Helpers ---------------------------------------------------------------

        /**
         * Espace Kernel (organisation freelance + agence) du chauffeur connecté. Sans lui, on ne crée rien :
         * message clair plutôt qu'une ressource rattachée à une autre organisation.
         */
        private Mono<KernelSpace> currentSpace() {
                return org.springframework.security.core.context.ReactiveSecurityContextHolder.getContext()
                                .mapNotNull(ctx -> ctx.getAuthentication() == null ? null
                                                : ctx.getAuthentication().getName())
                                .map(UUID::fromString)
                                .switchIfEmpty(Mono.error(new KernelSpaceNotReadyException(
                                                "Connectez-vous pour enregistrer un véhicule.")))
                                .flatMap(userId -> kernelSpaceRepository.findByUserId(userId)
                                                .defaultIfEmpty(KernelSpace.notStarted(userId)))
                                .flatMap(space -> space.isReady() ? Mono.just(space)
                                                : Mono.error(new KernelSpaceNotReadyException(space.explain())));
        }

        /**
         * Affecte la ressource à l'acteur Kernel du chauffeur connecté (claim actorId de son JWT,
         * déjà vérifié par JwtAuthenticationManager). Non bloquant : le véhicule reste créé.
         */
        private Mono<String> currentActorId() {
                return org.springframework.security.core.context.ReactiveSecurityContextHolder.getContext()
                                .mapNotNull(ctx -> ctx.getAuthentication() == null ? null
                                                : actorIdFromJwt(String.valueOf(ctx.getAuthentication().getCredentials())))
                                // un JWT sans claim actorId : repli sur GET /api/users/me
                                .switchIfEmpty(Mono.defer(() -> authApiClient.getMe()
                                                .mapNotNull(env -> env == null || env.data() == null ? null
                                                                : env.data().actorId())));
        }

        private Mono<Void> assignToCurrentActor(UUID resourceId) {
                return currentActorId()
                                .switchIfEmpty(Mono.fromRunnable(() -> log.warn(
                                                "⚠️ Ressource {} non affectée : actorId du chauffeur introuvable.", resourceId)))
                                .flatMap(actorId -> client.assignResource(resourceId.toString(),
                                                new VehicleApiClient.KernelAssignRequest("ACTOR", actorId))
                                                .doOnSuccess(r -> log.info("🔗 Ressource {} affectée à l'acteur {}",
                                                                resourceId, actorId)))
                                .onErrorResume(e -> {
                                        log.error("❌ Affectation de la ressource {} au chauffeur échouée : {}", resourceId,
                                                        e instanceof WebClientResponseException w
                                                                        ? w.getStatusCode() + " " + w.getResponseBodyAsString()
                                                                        : e.getMessage());
                                        return Mono.empty();
                                })
                                .then();
        }

        /**
         * resourceCode est unique par organisation côté Kernel (409 RESOURCE_CODE_DUPLICATE) : un code fixe
         * "VOITURE" n'autorisait qu'un seul véhicule. On le dérive donc de l'immatriculation.
         */
        static String resourceCode(String registrationNumber) {
                String plate = registrationNumber == null ? ""
                                : registrationNumber.toUpperCase().replaceAll("[^A-Z0-9]", "");
                return RESOURCE_CODE + "-" + (plate.isEmpty() ? UUID.randomUUID().toString().substring(0, 8) : plate);
        }

        static String actorIdFromJwt(String jwt) {
                String[] parts = jwt == null ? new String[0] : jwt.split("\\.");
                if (parts.length < 2) {
                        return null;
                }
                try {
                        var claims = new com.fasterxml.jackson.databind.ObjectMapper()
                                        .readTree(java.util.Base64.getUrlDecoder().decode(parts[1]));
                        return claims.hasNonNull("actorId") ? claims.get("actorId").asText() : null;
                } catch (Exception e) {
                        return null;
                }
        }

        private Mono<Vehicle> getCachedVehicle(UUID vehicleId) {
                return redisTemplate.opsForValue().get(REDIS_KEY_PREFIX + vehicleId)
                                .cast(String.class)
                                .map(json -> {
                                        try {
                                                return objectMapper.readValue(json, Vehicle.class);
                                        } catch (Exception e) {
                                                throw new IllegalStateException(e.getMessage(), e);
                                        }
                                })
                                .onErrorResume(e -> {
                                        log.warn("⚠️ Lecture cache véhicule {} impossible : {}", vehicleId,
                                                        e.getMessage());
                                        return Mono.empty();
                                });
        }

        /**
         * Construit le payload Kernel à partir du véhicule enrichi : organisation et agence du chauffeur,
         * resourceCode dérivé de l'immatriculation (injectés serveur, jamais fournis par le front).
         */
        private VehicleApiClient.KernelResourceRequest toResourceRequest(Vehicle v, KernelSpace space) {
                String name = (v.brand() != null && !v.brand().isBlank()) ? v.brand() : v.vehicleMakeId();
                String category = v.vehicleModelId();
                String serialNumber = (v.vehicleSerialNumber() != null && !v.vehicleSerialNumber().isBlank())
                                ? v.vehicleSerialNumber()
                                : v.registrationNumber();

                return new VehicleApiClient.KernelResourceRequest(
                                space.organizationId().toString(),
                                space.agencyId().toString(),
                                resourceCode(v.registrationNumber()),
                                name,
                                category,
                                serialNumber,
                                null, // latitude — pas de géoloc à la création d'un véhicule
                                null, // longitude
                                null, // ipAddress — uniquement pertinent si traceur GPS embarqué
                                null // macAddress
                );
        }

        /**
         * Fusionne les champs génériques renvoyés par le Kernel dans le véhicule
         * enrichi (source de vérité pour le reste).
         */
        private Vehicle mergeResourceIntoVehicle(VehicleApiClient.KernelResource res, Vehicle enriched) {
                UUID id = res.id() != null ? UUID.fromString(res.id()) : enriched.id();
                return new Vehicle(
                                id,
                                enriched.vehicleMakeId(),
                                enriched.vehicleModelId(),
                                enriched.transmissionTypeId(),
                                enriched.manufacturerId(),
                                enriched.vehicleSizeId(),
                                enriched.vehicleTypeId(),
                                enriched.fuelTypeId(),
                                enriched.vehicleSerialNumber(),
                                enriched.vehicleSerialPhoto(),
                                enriched.registrationNumber(),
                                enriched.registrationPhoto(),
                                enriched.tankCapacity(),
                                enriched.luggageMaxCapacity(),
                                enriched.totalSeatNumber(),
                                enriched.averageFuelConsumptionPerKm(),
                                enriched.mileageAtStart(),
                                enriched.mileageSinceCommissioning(),
                                enriched.vehicleAgeAtStart(),
                                res.name() != null ? res.name() : enriched.brand(),
                                enriched.illustrationImages(),
                                enriched.airConditioned(),
                                enriched.comfortable(),
                                enriched.soft(),
                                enriched.screen(),
                                enriched.wifi(),
                                enriched.tollCharge(),
                                enriched.carParking(),
                                enriched.alarm(),
                                enriched.stateTax(),
                                enriched.driverAllowance(),
                                enriched.pickupAndDrop(),
                                enriched.internet(),
                                enriched.petsAllow());
        }

        /**
         * Fusionne un patch partiel sur le véhicule existant (ne remplace que les
         * champs non-nuls/renseignés).
         */
        private Vehicle mergePartial(Vehicle existing, Vehicle partial) {
                return new Vehicle(
                                existing.id(),
                                orDefault(partial.vehicleMakeId(), existing.vehicleMakeId()),
                                orDefault(partial.vehicleModelId(), existing.vehicleModelId()),
                                orDefault(partial.transmissionTypeId(), existing.transmissionTypeId()),
                                orDefault(partial.manufacturerId(), existing.manufacturerId()),
                                orDefault(partial.vehicleSizeId(), existing.vehicleSizeId()),
                                orDefault(partial.vehicleTypeId(), existing.vehicleTypeId()),
                                orDefault(partial.fuelTypeId(), existing.fuelTypeId()),
                                orDefault(partial.vehicleSerialNumber(), existing.vehicleSerialNumber()),
                                orDefault(partial.vehicleSerialPhoto(), existing.vehicleSerialPhoto()),
                                orDefault(partial.registrationNumber(), existing.registrationNumber()),
                                orDefault(partial.registrationPhoto(), existing.registrationPhoto()),
                                partial.tankCapacity() > 0 ? partial.tankCapacity() : existing.tankCapacity(),
                                partial.luggageMaxCapacity() > 0 ? partial.luggageMaxCapacity()
                                                : existing.luggageMaxCapacity(),
                                partial.totalSeatNumber() > 0 ? partial.totalSeatNumber() : existing.totalSeatNumber(),
                                partial.averageFuelConsumptionPerKm() > 0 ? partial.averageFuelConsumptionPerKm()
                                                : existing.averageFuelConsumptionPerKm(),
                                partial.mileageAtStart() > 0 ? partial.mileageAtStart() : existing.mileageAtStart(),
                                partial.mileageSinceCommissioning() > 0 ? partial.mileageSinceCommissioning()
                                                : existing.mileageSinceCommissioning(),
                                partial.vehicleAgeAtStart() > 0 ? partial.vehicleAgeAtStart()
                                                : existing.vehicleAgeAtStart(),
                                orDefault(partial.brand(), existing.brand()),
                                (partial.illustrationImages() != null && !partial.illustrationImages().isEmpty())
                                                ? partial.illustrationImages()
                                                : existing.illustrationImages(),
                                partial.airConditioned(),
                                partial.comfortable(),
                                partial.soft(),
                                partial.screen(),
                                partial.wifi(),
                                partial.tollCharge(),
                                partial.carParking(),
                                partial.alarm(),
                                partial.stateTax(),
                                partial.driverAllowance(),
                                partial.pickupAndDrop(),
                                partial.internet(),
                                partial.petsAllow());
        }

        private String orDefault(String value, String fallback) {
                return (value != null && !value.isBlank()) ? value : fallback;
        }

        private Vehicle emptyVehicleTemplate(UUID id) {
                return Vehicle.builder().id(id).illustrationImages(Collections.emptyList()).build();
        }
}