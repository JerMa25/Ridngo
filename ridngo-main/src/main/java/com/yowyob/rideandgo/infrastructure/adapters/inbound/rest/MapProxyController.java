package com.yowyob.rideandgo.infrastructure.adapters.inbound.rest;

import com.yowyob.rideandgo.application.service.MapGatewayService;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;

/**
 * Passerelle REST vers Yowyob Location & Maps Platform (map.yowyob.com) : le web et le mobile n'appellent
 * jamais la plateforme directement (ses identifiants restent sur le serveur). Public : les tuiles sont chargées
 * par la carte sans jeton et la page d'accueil montre la carte avant connexion.
 */
@RestController
@RequestMapping("/api/v1/maps")
@RequiredArgsConstructor
@Tag(name = "Maps-Controller", description = "Yowyob Maps Platform (géocodage, lieux, itinéraires, tuiles)")
public class MapProxyController {

    private static final int MAX_QUERY_LENGTH = 120;
    private static final int MAX_POINTS = 25;

    private final MapGatewayService mapGatewayService;

    @GetMapping("/places/autocomplete")
    @Operation(summary = "Suggestions de lieux pendant la saisie")
    public Mono<List<MapApiClient.SearchSuggestion>> autocomplete(
            @RequestParam String prefix,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon) {
        String q = query(prefix);
        if (q == null) return Mono.just(List.of());
        boolean near = validPoint(lat, lon);
        return mapGatewayService.autocomplete(q, near ? lat : null, near ? lon : null);
    }

    @GetMapping("/places/search")
    @Operation(summary = "Recherche de lieux")
    public Mono<List<MapApiClient.SearchSuggestion>> searchPlaces(
            @RequestParam String query,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Double radiusMeters) {
        String q = query(query);
        if (q == null) return Mono.just(List.of());
        boolean near = validPoint(lat, lon);
        return mapGatewayService.searchPlaces(q, near ? lat : null, near ? lon : null, category, radiusMeters);
    }

    @GetMapping("/places/nearby")
    @Operation(summary = "Lieux autour d'un point")
    public Mono<List<MapApiClient.SearchSuggestion>> nearbyPlaces(
            @RequestParam Double lat,
            @RequestParam Double lon,
            @RequestParam(required = false) Double radiusMeters) {
        requirePoint(lat, lon);
        return mapGatewayService.nearbyPlaces(lat, lon, radiusMeters);
    }

    @GetMapping("/geocode/forward")
    @Operation(summary = "Adresse → coordonnées")
    public Mono<List<MapApiClient.GeocodeResult>> forwardGeocode(
            @RequestParam String query,
            @RequestParam(required = false) String localeHint,
            @RequestParam(required = false) String biasArea) {
        String q = query(query);
        if (q == null) return Mono.just(List.of());
        return mapGatewayService.forwardGeocode(q, localeHint, biasArea);
    }

    @GetMapping("/geocode/reverse")
    @Operation(summary = "Coordonnées → adresse la plus proche")
    public Mono<MapApiClient.ReverseGeocodeResult> reverseGeocode(
            @RequestParam Double lat,
            @RequestParam Double lon) {
        requirePoint(lat, lon);
        return mapGatewayService.reverseGeocode(lat, lon);
    }

    @PostMapping("/routing/route")
    @Operation(summary = "Itinéraire (503 si la carte Yowyob est indisponible)")
    public Mono<MapApiClient.RouteProposal> computeRoute(@RequestBody RouteRequest request) {
        requirePoints(request.waypoints(), 2);
        return mapGatewayService.computeRoute(request.waypoints(), request.mode());
    }

    @PostMapping("/routing/matrix")
    @Operation(summary = "Matrice distances / durées")
    public Mono<MapApiClient.DistanceMatrix> computeMatrix(@RequestBody MatrixRequest request) {
        requirePoints(request.origins(), 1);
        requirePoints(request.destinations(), 1);
        return mapGatewayService.computeMatrix(request.origins(), request.destinations(), request.mode());
    }

    @GetMapping("/tiles/styles/{themeType}")
    @Operation(summary = "Style de carte (LIGHT, DARK, BRANDED, OVERLAY)")
    public Mono<MapApiClient.MapStyle> getStyle(@PathVariable String themeType) {
        return mapGatewayService.getStyle(themeType);
    }

    @PostMapping("/tiles/sessions")
    @Operation(summary = "Jeton de session de tuiles")
    public Mono<MapApiClient.IssuedTileSession> issueTileSession(@RequestBody TileSessionRequest request) {
        return mapGatewayService.issueTileSession(
                request.originHost(),
                request.tileSetIds() != null && !request.tileSetIds().isEmpty() ? request.tileSetIds() : Set.of("default"),
                Boolean.TRUE.equals(request.includeTerrain()));
    }

    @GetMapping("/tiles/tilesets/{tileSetId}/{z}/{x}/{y}")
    @Operation(summary = "Tuile de carte")
    public Mono<ResponseEntity<byte[]>> getTile(
            @PathVariable String tileSetId,
            @PathVariable int z,
            @PathVariable int x,
            @PathVariable int y) {
        return mapGatewayService.getTile(tileSetId, z, x, y);
    }

    private static String query(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String q = raw.strip();
        return q.length() > MAX_QUERY_LENGTH ? q.substring(0, MAX_QUERY_LENGTH) : q;
    }

    private static boolean validPoint(Double lat, Double lon) {
        return lat != null && lon != null && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }

    private static void requirePoint(Double lat, Double lon) {
        if (!validPoint(lat, lon)) {
            throw new IllegalArgumentException("Coordonnées invalides.");
        }
    }

    private static void requirePoints(List<MapApiClient.GeoPointDto> points, int min) {
        if (points == null || points.size() < min || points.size() > MAX_POINTS
                || points.stream().anyMatch(p -> p == null || !validPoint(p.lat(), p.lon()))) {
            throw new IllegalArgumentException("Points invalides (de " + min + " à " + MAX_POINTS + " points).");
        }
    }

    public record RouteRequest(List<MapApiClient.GeoPointDto> waypoints, String mode) {}
    public record MatrixRequest(List<MapApiClient.GeoPointDto> origins, List<MapApiClient.GeoPointDto> destinations, String mode) {}
    public record TileSessionRequest(String originHost, Set<String> tileSetIds, Boolean includeTerrain) {}
}
