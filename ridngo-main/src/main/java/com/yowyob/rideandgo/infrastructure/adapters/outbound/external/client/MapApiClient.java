package com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;

/**
 * Client HTTP vers la plateforme cartographique mutualisée Yowyob Location & Maps Platform.
 * Base URL : https://map.yowyob.com — Swagger : https://map.yowyob.com/swagger-ui/index.html
 * Authentification : X-Client-Id / X-Api-Key de l'application (+ jeton de l'utilisateur s'il y en a un).
 *
 * Les réponses sont lues en JsonNode : derrière la passerelle Yowyob elles peuvent arriver nues ou dans
 * l'enveloppe {success, data, message, errorCode} ; MapGatewayService les déballe puis les convertit.
 */
@HttpExchange("/maas-api/v1")
public interface MapApiClient {

    // ─── PLACES & AUTOCOMPLETE ───────────────────────────────────────────────

    @GetExchange("/places/autocomplete")
    Mono<JsonNode> autocomplete(
            @RequestParam("prefix") String prefix,
            @RequestParam(value = "lat", required = false) Double lat,
            @RequestParam(value = "lon", required = false) Double lon);

    @GetExchange("/places/search")
    Mono<JsonNode> searchPlaces(
            @RequestParam("query") String query,
            @RequestParam(value = "lat", required = false) Double lat,
            @RequestParam(value = "lon", required = false) Double lon,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "radiusMeters", required = false) Double radiusMeters);

    /** Rend des {@link Place} (et non des suggestions). */
    @GetExchange("/places/nearby")
    Mono<JsonNode> nearbyPlaces(
            @RequestParam("lat") Double lat,
            @RequestParam("lon") Double lon,
            @RequestParam(value = "radiusMeters", required = false) Double radiusMeters);

    // ─── GEOCODING ───────────────────────────────────────────────────────────

    @GetExchange("/geocode/forward")
    Mono<JsonNode> forwardGeocode(
            @RequestParam("query") String query,
            @RequestParam(value = "localeHint", required = false) String localeHint,
            @RequestParam(value = "biasArea", required = false) String biasArea);

    @GetExchange("/geocode/reverse")
    Mono<JsonNode> reverseGeocode(
            @RequestParam("lat") Double lat,
            @RequestParam("lon") Double lon);

    // ─── ROUTING ─────────────────────────────────────────────────────────────

    @PostExchange("/routing/route")
    Mono<JsonNode> computeRoute(@RequestBody RouteRequestBody request);

    @PostExchange("/routing/matrix")
    Mono<JsonNode> computeMatrix(@RequestBody MatrixRequestBody request);

    // ─── TILES & STYLES (les tuiles elles-mêmes passent par le WebClient brut) ─

    @GetExchange("/tiles/styles/{themeType}")
    Mono<JsonNode> getStyle(@PathVariable("themeType") String themeType);

    @PostExchange("/tiles/sessions")
    Mono<JsonNode> issueTileSession(@RequestBody TileSessionRequestBody request);

    // ─── TRACKING ────────────────────────────────────────────────────────────

    @PostExchange("/tracking/positions")
    Mono<Void> recordPosition(@RequestBody RecordPositionBody body);

    // ─── DTOs (schémas de /v3/api-docs) ──────────────────────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    record LatLonGeoPoint(Double lat, Double lon) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeoPoint(Double latitude, Double longitude) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeoPointDto(Double lat, Double lon) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PlaceId(String value) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchSuggestion(
            String label,
            PlaceId placeId,
            LatLonGeoPoint location,
            Double score,
            String category,
            String kind,
            String address,
            String source,
            String ref) {}

    /** Réponse de /places/nearby. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Place(
            PlaceId id,
            String name,
            String category,
            LatLonGeoPoint location,
            Boolean verified) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeocodeResult(
            String matchedAddress,
            LatLonGeoPoint location,
            Double confidence,
            String matchType) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReverseGeocodeResult(
            LatLonGeoPoint location,
            String nearestAddress,
            Double distanceMeters) {}

    record RouteRequestBody(
            List<GeoPointDto> waypoints,
            String mode,
            String profileId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RouteInstruction(
            String text,
            Double distanceMeters,
            String maneuverType) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RouteResult(
            Double distanceMeters,
            String duration,
            String encodedGeometry,
            List<GeoPoint> corridorPoints,
            List<RouteInstruction> instructions,
            String classification,
            String displayColorHint) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RouteProposal(
            String requestId,
            List<RouteResult> routes,
            String generatedAt,
            String organizationId) {}

    record MatrixRequestBody(
            List<GeoPointDto> origins,
            List<GeoPointDto> destinations,
            String mode) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DistanceMatrix(
            List<List<Double>> distancesMeters,
            List<List<Double>> durationsSeconds) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MapStyle(
            String name,
            String themeType,
            String styleJson,
            Integer version,
            String publishedAt) {}

    record TileSessionRequestBody(
            String originHost,
            Set<String> tileSetIds,
            Boolean includeTerrain) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record IssuedTileSession(
            String token,
            String expiresAt) {}

    record RecordPositionBody(
            String subjectId,
            Boolean consentGranted,
            String consentGrantedAt,
            Double latitude,
            Double longitude,
            String recordedAt,
            Double accuracyMeters) {}
}
