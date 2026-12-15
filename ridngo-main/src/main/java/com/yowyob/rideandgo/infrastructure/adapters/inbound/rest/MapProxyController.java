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
 * Passerelle REST vers Yowyob Location & Maps Platform (map.yowyob.com).
 * Permet au web et au mobile d'accéder aux tuiles, styles, géocodage,
 * recherche de lieux et calcul d'itinéraire avec authentification plateforme mutualisée.
 */
@RestController
@RequestMapping("/api/v1/maps")
@RequiredArgsConstructor
@Tag(name = "Maps-Controller", description = "Yowyob Maps Platform integration (geocoding, places, routing, tiles)")
public class MapProxyController {

    private final MapGatewayService mapGatewayService;

    @GetMapping("/places/autocomplete")
    @Operation(summary = "Autocomplete places via Yowyob Maps")
    public Mono<List<MapApiClient.SearchSuggestion>> autocomplete(
            @RequestParam String prefix,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon) {
        return mapGatewayService.autocomplete(prefix, lat, lon);
    }

    @GetMapping("/places/search")
    @Operation(summary = "Search places via Yowyob Maps")
    public Mono<List<MapApiClient.SearchSuggestion>> searchPlaces(
            @RequestParam String query,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Double radiusMeters) {
        return mapGatewayService.searchPlaces(query, lat, lon, category, radiusMeters);
    }

    @GetMapping("/places/nearby")
    @Operation(summary = "Find nearby places via Yowyob Maps")
    public Mono<List<MapApiClient.SearchSuggestion>> nearbyPlaces(
            @RequestParam Double lat,
            @RequestParam Double lon,
            @RequestParam(required = false) Double radiusMeters) {
        return mapGatewayService.nearbyPlaces(lat, lon, radiusMeters);
    }

    @GetMapping("/geocode/forward")
    @Operation(summary = "Forward geocode an address via Yowyob Maps")
    public Mono<List<MapApiClient.GeocodeResult>> forwardGeocode(
            @RequestParam String query,
            @RequestParam(required = false) String localeHint,
            @RequestParam(required = false) String biasArea) {
        return mapGatewayService.forwardGeocode(query, localeHint, biasArea);
    }

    @GetMapping("/geocode/reverse")
    @Operation(summary = "Reverse geocode coordinates via Yowyob Maps")
    public Mono<MapApiClient.ReverseGeocodeResult> reverseGeocode(
            @RequestParam Double lat,
            @RequestParam Double lon) {
        return mapGatewayService.reverseGeocode(lat, lon);
    }

    @PostMapping("/routing/route")
    @Operation(summary = "Compute route via Yowyob Maps")
    public Mono<MapApiClient.RouteProposal> computeRoute(@RequestBody RouteRequest request) {
        String mode = (request.mode() == null || request.mode().isBlank()) ? "CAR" : request.mode();
        return mapGatewayService.computeRoute(request.waypoints(), mode);
    }

    @PostMapping("/routing/matrix")
    @Operation(summary = "Compute distance/duration matrix via Yowyob Maps")
    public Mono<MapApiClient.DistanceMatrix> computeMatrix(@RequestBody MatrixRequest request) {
        String mode = (request.mode() == null || request.mode().isBlank()) ? "CAR" : request.mode();
        return mapGatewayService.computeMatrix(request.origins(), request.destinations(), mode);
    }

    @GetMapping("/tiles/styles/{themeType}")
    @Operation(summary = "Get Yowyob Maps style JSON by theme (LIGHT, DARK, BRANDED)")
    public Mono<MapApiClient.MapStyle> getStyle(@PathVariable String themeType) {
        return mapGatewayService.getStyle(themeType);
    }

    @PostMapping("/tiles/sessions")
    @Operation(summary = "Issue a Yowyob Maps tile session token")
    public Mono<MapApiClient.IssuedTileSession> issueTileSession(@RequestBody TileSessionRequest request) {
        return mapGatewayService.issueTileSession(
                request.originHost(),
                request.tileSetIds() != null ? request.tileSetIds() : Set.of("default"),
                Boolean.TRUE.equals(request.includeTerrain()));
    }

    @GetMapping("/tiles/tilesets/{tileSetId}/{z}/{x}/{y}")
    @Operation(summary = "Fetch a map tile from Yowyob Maps")
    public Mono<ResponseEntity<byte[]>> getTile(
            @PathVariable String tileSetId,
            @PathVariable int z,
            @PathVariable int x,
            @PathVariable int y) {
        return mapGatewayService.getTile(tileSetId, z, x, y);
    }

    public record RouteRequest(List<MapApiClient.GeoPointDto> waypoints, String mode) {}
    public record MatrixRequest(List<MapApiClient.GeoPointDto> origins, List<MapApiClient.GeoPointDto> destinations, String mode) {}
    public record TileSessionRequest(String originHost, Set<String> tileSetIds, Boolean includeTerrain) {}
}
