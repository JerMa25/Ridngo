package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Service passerelle vers Yowyob Location & Maps Platform (map.yowyob.com).
 * Centralise le géocodage, la recherche de lieux, le calcul d'itinéraire,
 * les styles/tuiles et le suivi de position.
 */
@Slf4j
@Service
public class MapGatewayService {

    private final MapApiClient mapApiClient;
    private final WebClient mapRawWebClient;

    public MapGatewayService(
            MapApiClient mapApiClient,
            @Qualifier("mapRawWebClient") WebClient mapRawWebClient) {
        this.mapApiClient = mapApiClient;
        this.mapRawWebClient = mapRawWebClient;
    }

    public Mono<List<MapApiClient.SearchSuggestion>> autocomplete(String prefix, Double lat, Double lon) {
        return mapApiClient.autocomplete(prefix, lat, lon)
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps autocomplete fallback (prefix={}): {}", prefix, e.getMessage());
                    return Mono.just(List.of());
                });
    }

    public Mono<List<MapApiClient.SearchSuggestion>> searchPlaces(
            String query, Double lat, Double lon, String category, Double radiusMeters) {
        return mapApiClient.searchPlaces(query, lat, lon, category, radiusMeters)
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps searchPlaces fallback (query={}): {}", query, e.getMessage());
                    return Mono.just(List.of());
                });
    }

    public Mono<List<MapApiClient.SearchSuggestion>> nearbyPlaces(Double lat, Double lon, Double radiusMeters) {
        return mapApiClient.nearbyPlaces(lat, lon, radiusMeters)
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps nearbyPlaces fallback: {}", e.getMessage());
                    return Mono.just(List.of());
                });
    }

    public Mono<List<MapApiClient.GeocodeResult>> forwardGeocode(String query, String localeHint, String biasArea) {
        return mapApiClient.forwardGeocode(query, localeHint, biasArea)
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps forwardGeocode fallback (query={}): {}", query, e.getMessage());
                    return Mono.just(List.of());
                });
    }

    public Mono<MapApiClient.ReverseGeocodeResult> reverseGeocode(Double lat, Double lon) {
        return mapApiClient.reverseGeocode(lat, lon)
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps reverseGeocode fallback ({}, {}): {}", lat, lon, e.getMessage());
                    return Mono.just(new MapApiClient.ReverseGeocodeResult(
                            new MapApiClient.LatLonGeoPoint(lat, lon),
                            String.format("%.4f, %.4f", lat, lon),
                            0.0));
                });
    }

    public Mono<MapApiClient.RouteProposal> computeRoute(List<MapApiClient.GeoPointDto> waypoints, String mode) {
        String effectiveMode = (mode == null || mode.isBlank()) ? "CAR" : mode;
        return mapApiClient.computeRoute(new MapApiClient.RouteRequestBody(waypoints, effectiveMode, null));
    }

    public Mono<MapApiClient.DistanceMatrix> computeMatrix(
            List<MapApiClient.GeoPointDto> origins,
            List<MapApiClient.GeoPointDto> destinations,
            String mode) {
        String effectiveMode = (mode == null || mode.isBlank()) ? "CAR" : mode;
        return mapApiClient.computeMatrix(new MapApiClient.MatrixRequestBody(origins, destinations, effectiveMode));
    }

    public Mono<MapApiClient.MapStyle> getStyle(String themeType) {
        String effectiveTheme = (themeType == null || themeType.isBlank()) ? "LIGHT" : themeType.toUpperCase();
        return mapApiClient.getStyle(effectiveTheme);
    }

    public Mono<MapApiClient.IssuedTileSession> issueTileSession(String originHost, Set<String> tileSetIds, boolean includeTerrain) {
        return mapApiClient.issueTileSession(new MapApiClient.TileSessionRequestBody(originHost, tileSetIds, includeTerrain));
    }

    public Mono<ResponseEntity<byte[]>> getTile(String tileSetId, int z, int x, int y) {
        return mapRawWebClient.get()
                .uri("/maas-api/v1/tiles/tilesets/{tileSetId}/{z}/{x}/{y}", tileSetId, z, x, y)
                .exchangeToMono(resp -> {
                    if (resp.statusCode().is2xxSuccessful()) {
                        MediaType contentType = resp.headers().contentType().orElse(MediaType.APPLICATION_OCTET_STREAM);
                        return resp.bodyToMono(byte[].class)
                                .map(bytes -> ResponseEntity.ok()
                                        .contentType(contentType)
                                        .header("Cache-Control", "public, max-age=3600")
                                        .body(bytes));
                    }
                    return resp.releaseBody().then(Mono.just(ResponseEntity.status(resp.statusCode()).build()));
                });
    }

    public Mono<Void> recordPosition(String subjectId, Double latitude, Double longitude) {
        if (subjectId == null || latitude == null || longitude == null) {
            return Mono.empty();
        }
        String now = Instant.now().toString();
        return mapApiClient.recordPosition(new MapApiClient.RecordPositionBody(
                        subjectId, true, now, latitude, longitude, now, 10.0))
                .onErrorResume(e -> {
                    log.debug("Yowyob Maps recordPosition skipped: {}", e.getMessage());
                    return Mono.empty();
                });
    }

    /**
     * Parse une durée ISO-8601 (ex: "PT12M30S") ou numérique en secondes.
     */
    public static double parseDurationSeconds(String raw) {
        if (raw == null || raw.isBlank()) return 0.0;
        try {
            return Duration.parse(raw.trim()).toMillis() / 1000.0;
        } catch (Exception ignored) {
            try {
                return Double.parseDouble(raw.trim());
            } catch (Exception ignored2) {
                return 0.0;
            }
        }
    }
}
