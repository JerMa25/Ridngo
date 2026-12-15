package com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
 * Base URL : https://map.yowyob.com
 * Swagger  : https://map.yowyob.com/swagger-ui/index.html
 */
@HttpExchange("/maas-api/v1")
public interface MapApiClient {

    // ─── PLACES & AUTOCOMPLETE ───────────────────────────────────────────────

    @GetExchange("/places/autocomplete")
    Mono<List<SearchSuggestion>> autocomplete(
            @RequestParam("prefix") String prefix,
            @RequestParam(value = "lat", required = false) Double lat,
            @RequestParam(value = "lon", required = false) Double lon);

    @GetExchange("/places/search")
    Mono<List<SearchSuggestion>> searchPlaces(
            @RequestParam("query") String query,
            @RequestParam(value = "lat", required = false) Double lat,
            @RequestParam(value = "lon", required = false) Double lon,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "radiusMeters", required = false) Double radiusMeters);

    @GetExchange("/places/nearby")
    Mono<List<SearchSuggestion>> nearbyPlaces(
            @RequestParam("lat") Double lat,
            @RequestParam("lon") Double lon,
            @RequestParam(value = "radiusMeters", required = false) Double radiusMeters);

    // ─── GEOCODING ───────────────────────────────────────────────────────────

    @GetExchange("/geocode/forward")
    Mono<List<GeocodeResult>> forwardGeocode(
            @RequestParam("query") String query,
            @RequestParam(value = "localeHint", required = false) String localeHint,
            @RequestParam(value = "biasArea", required = false) String biasArea);

    @GetExchange("/geocode/reverse")
    Mono<ReverseGeocodeResult> reverseGeocode(
            @RequestParam("lat") Double lat,
            @RequestParam("lon") Double lon);

    // ─── ROUTING ─────────────────────────────────────────────────────────────

    @PostExchange("/routing/route")
    Mono<RouteProposal> computeRoute(@RequestBody RouteRequestBody request);

    @PostExchange("/routing/matrix")
    Mono<DistanceMatrix> computeMatrix(@RequestBody MatrixRequestBody request);

    // ─── TILES & STYLES ──────────────────────────────────────────────────────

    @GetExchange("/tiles/styles/{themeType}")
    Mono<MapStyle> getStyle(@PathVariable("themeType") String themeType);

    @GetExchange("/tiles/styles/by-name/{name}")
    Mono<MapStyle> getStyleByName(@PathVariable("name") String name);

    @PostExchange("/tiles/sessions")
    Mono<IssuedTileSession> issueTileSession(@RequestBody TileSessionRequestBody request);

    // ─── TRACKING ────────────────────────────────────────────────────────────

    @PostExchange("/tracking/positions")
    Mono<Void> recordPosition(@RequestBody RecordPositionBody body);

    @GetExchange("/tracking/positions/{entityId}")
    Mono<TrackedEntity> getCurrentPosition(@PathVariable("entityId") String entityId);

    // ─── DTOs ────────────────────────────────────────────────────────────────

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

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TrackedEntity(
            GeoPoint currentPosition,
            String lastSeenAt,
            String status) {}
}
