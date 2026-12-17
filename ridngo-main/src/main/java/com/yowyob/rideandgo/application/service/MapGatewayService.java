package com.yowyob.rideandgo.application.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yowyob.rideandgo.domain.exception.MapUnavailableException;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Passerelle vers Yowyob Location & Maps Platform (map.yowyob.com), seule source cartographique de RidnGo :
 * tuiles, recherche de lieux, géocodage, itinéraires et suivi de position, pour le web et le mobile.
 *
 * Si la plateforme refuse l'application (identifiants) ou ne répond pas, elle n'est plus appelée pendant
 * une minute : sans ça, chaque tuile de chaque carte refaisait un appel voué à l'échec. Les tuiles ont leur
 * propre pause : une tuile en échec ne coupe ni la recherche ni les itinéraires.
 */
@Slf4j
@Service
public class MapGatewayService {

    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(12);
    private static final Duration PAUSE_AFTER_FAILURE = Duration.ofMinutes(1);
    private static final Pattern TILE_SET_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Set<String> MODES = Set.of("CAR", "MOTORCYCLE", "BICYCLE", "PEDESTRIAN", "TRUCK");
    private static final Set<String> THEMES = Set.of("LIGHT", "DARK", "BRANDED", "OVERLAY");

    private static final TypeReference<List<SearchSuggestion>> SUGGESTIONS = new TypeReference<>() {};
    private static final TypeReference<List<Place>> PLACES = new TypeReference<>() {};
    private static final TypeReference<List<GeocodeResult>> GEOCODES = new TypeReference<>() {};
    private static final TypeReference<ReverseGeocodeResult> REVERSE = new TypeReference<>() {};
    private static final TypeReference<RouteProposal> ROUTE = new TypeReference<>() {};
    private static final TypeReference<DistanceMatrix> MATRIX = new TypeReference<>() {};
    private static final TypeReference<MapStyle> STYLE = new TypeReference<>() {};
    private static final TypeReference<IssuedTileSession> TILE_SESSION = new TypeReference<>() {};

    private final MapApiClient mapApiClient;
    private final WebClient mapRawWebClient;
    private final ObjectMapper objectMapper;
    private final AtomicReference<Instant> pausedUntil = new AtomicReference<>(Instant.EPOCH);
    private final AtomicReference<Instant> tilesPausedUntil = new AtomicReference<>(Instant.EPOCH);

    public MapGatewayService(
            MapApiClient mapApiClient,
            @Qualifier("mapRawWebClient") WebClient mapRawWebClient,
            ObjectMapper objectMapper) {
        this.mapApiClient = mapApiClient;
        this.mapRawWebClient = mapRawWebClient;
        this.objectMapper = objectMapper;
    }

    // ─── Lieux ─────────────────────────────────────────────────────────────────

    /** Suggestions pendant la saisie ; liste vide si la carte est indisponible (la saisie reste possible). */
    public Mono<List<SearchSuggestion>> autocomplete(String prefix, Double lat, Double lon) {
        return call("autocomplete", () -> mapApiClient.autocomplete(prefix, lat, lon), SUGGESTIONS)
                .map(MapGatewayService::locatedSuggestions)
                .onErrorReturn(List.of());
    }

    public Mono<List<SearchSuggestion>> searchPlaces(
            String query, Double lat, Double lon, String category, Double radiusMeters) {
        return call("search", () -> mapApiClient.searchPlaces(query, lat, lon, category, radiusMeters), SUGGESTIONS)
                .map(MapGatewayService::locatedSuggestions)
                .onErrorReturn(List.of());
    }

    /** /places/nearby rend des Place : présentés comme des suggestions, comme les autres recherches. */
    public Mono<List<SearchSuggestion>> nearbyPlaces(Double lat, Double lon, Double radiusMeters) {
        return call("nearby", () -> mapApiClient.nearbyPlaces(lat, lon, radiusMeters), PLACES)
                .map(places -> places.stream()
                        .filter(p -> p.location() != null && p.location().lat() != null && p.location().lon() != null)
                        .map(p -> new SearchSuggestion(p.name(), p.id(), p.location(), null, p.category(), null,
                                null, "YOWYOB", p.id() != null ? p.id().value() : null))
                        .toList())
                .onErrorReturn(List.of());
    }

    // ─── Géocodage ─────────────────────────────────────────────────────────────

    public Mono<List<GeocodeResult>> forwardGeocode(String query, String localeHint, String biasArea) {
        return call("geocode", () -> mapApiClient.forwardGeocode(query, localeHint, biasArea), GEOCODES)
                .map(results -> results.stream()
                        .filter(r -> r.location() != null && r.location().lat() != null && r.location().lon() != null)
                        .toList())
                .onErrorReturn(List.of());
    }

    /** Adresse la plus proche ; à défaut (carte indisponible, rien trouvé) les coordonnées. */
    public Mono<ReverseGeocodeResult> reverseGeocode(Double lat, Double lon) {
        ReverseGeocodeResult coordinatesOnly = new ReverseGeocodeResult(
                new LatLonGeoPoint(lat, lon), String.format(Locale.ROOT, "%.4f, %.4f", lat, lon), 0.0);
        return call("reverse", () -> mapApiClient.reverseGeocode(lat, lon), REVERSE)
                .filter(r -> r.nearestAddress() != null && !r.nearestAddress().isBlank())
                .defaultIfEmpty(coordinatesOnly)
                .onErrorReturn(coordinatesOnly);
    }

    // ─── Itinéraires ───────────────────────────────────────────────────────────

    /** Itinéraire ; MapUnavailableException (503) si la carte ne peut pas le calculer. */
    public Mono<RouteProposal> computeRoute(List<GeoPointDto> waypoints, String mode) {
        String travelMode = modeOf(mode); // mode inconnu : 400, pas « carte indisponible »
        return call("route", () -> mapApiClient.computeRoute(new RouteRequestBody(waypoints, travelMode, null)), ROUTE)
                .filter(p -> p.routes() != null && !p.routes().isEmpty())
                .map(MapGatewayService::withCorridorPoints)
                .switchIfEmpty(Mono.error(new MapUnavailableException()));
    }

    /** Le web et le mobile tracent corridorPoints : complétés depuis encodedGeometry quand ils manquent. */
    static RouteProposal withCorridorPoints(RouteProposal proposal) {
        List<RouteResult> routes = proposal.routes().stream()
                .map(r -> (r.corridorPoints() == null || r.corridorPoints().size() < 2)
                        && r.encodedGeometry() != null && !r.encodedGeometry().isBlank()
                        ? new RouteResult(r.distanceMeters(), r.duration(), r.encodedGeometry(),
                                decodePolyline(r.encodedGeometry()), r.instructions(), r.classification(),
                                r.displayColorHint())
                        : r)
                .toList();
        return new RouteProposal(proposal.requestId(), routes, proposal.generatedAt(), proposal.organizationId());
    }

    /** Polyline encodée (algorithme Google), précision 1e5, ou 1e6 si 1e5 donne des latitudes impossibles. */
    static List<GeoPoint> decodePolyline(String encoded) {
        List<GeoPoint> points = decodePolyline(encoded, 1e5);
        boolean plausible = points.stream().allMatch(p -> Math.abs(p.latitude()) <= 90 && Math.abs(p.longitude()) <= 180);
        return plausible ? points : decodePolyline(encoded, 1e6);
    }

    private static List<GeoPoint> decodePolyline(String encoded, double precision) {
        List<GeoPoint> points = new java.util.ArrayList<>();
        int index = 0;
        long lat = 0;
        long lon = 0;
        try {
            while (index < encoded.length()) {
                long[] delta = new long[2];
                for (int k = 0; k < 2; k++) {
                    long result = 0;
                    int shift = 0;
                    int b;
                    do {
                        b = encoded.charAt(index++) - 63;
                        result |= (long) (b & 0x1f) << shift;
                        shift += 5;
                    } while (b >= 0x20);
                    delta[k] = (result & 1) != 0 ? ~(result >> 1) : result >> 1;
                }
                lat += delta[0];
                lon += delta[1];
                points.add(new GeoPoint(lat / precision, lon / precision));
            }
        } catch (StringIndexOutOfBoundsException truncated) {
            log.warn("Yowyob Maps : géométrie d'itinéraire tronquée ({} points lus)", points.size());
        }
        return points;
    }

    public Mono<DistanceMatrix> computeMatrix(List<GeoPointDto> origins, List<GeoPointDto> destinations, String mode) {
        String travelMode = modeOf(mode);
        return call("matrix", () -> mapApiClient.computeMatrix(new MatrixRequestBody(origins, destinations, travelMode)), MATRIX);
    }

    // ─── Tuiles et styles ──────────────────────────────────────────────────────

    public Mono<MapStyle> getStyle(String themeType) {
        String theme = themeType == null ? "LIGHT" : themeType.toUpperCase(Locale.ROOT);
        if (!THEMES.contains(theme)) {
            return Mono.error(new IllegalArgumentException("Thème de carte inconnu : " + themeType));
        }
        return call("style", () -> mapApiClient.getStyle(theme), STYLE);
    }

    public Mono<IssuedTileSession> issueTileSession(String originHost, Set<String> tileSetIds, boolean includeTerrain) {
        return call("tile-session",
                () -> mapApiClient.issueTileSession(new TileSessionRequestBody(originHost, tileSetIds, includeTerrain)),
                TILE_SESSION);
    }

    /**
     * Tuile relayée telle quelle (type de contenu compris), gardée 1 h par le navigateur. Carte indisponible :
     * 503 sans cache, pour que la carte se remplisse dès que la plateforme répond de nouveau.
     */
    public Mono<ResponseEntity<byte[]>> getTile(String tileSetId, int z, int x, int y) {
        if (!validTile(tileSetId, z, x, y)) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        if (paused(tilesPausedUntil)) {
            return Mono.just(unavailableTile());
        }
        return mapRawWebClient.get()
                .uri("/maas-api/v1/tiles/tilesets/{tileSetId}/{z}/{x}/{y}", tileSetId, z, x, y)
                .exchangeToMono(resp -> {
                    HttpStatusCode status = resp.statusCode();
                    if (status.is2xxSuccessful()) {
                        MediaType type = resp.headers().contentType().orElse(MediaType.APPLICATION_OCTET_STREAM);
                        // tuiles vectorielles (.pbf) souvent stockées compressées : l'encodage suit les octets
                        String encoding = resp.headers().asHttpHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
                        return resp.bodyToMono(byte[].class)
                                .map(bytes -> {
                                    ResponseEntity.BodyBuilder ok = ResponseEntity.ok()
                                            .contentType(type)
                                            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600");
                                    if (encoding != null && !encoding.isBlank()) {
                                        ok.header(HttpHeaders.CONTENT_ENCODING, encoding);
                                    }
                                    return ok.body(bytes);
                                })
                                .defaultIfEmpty(ResponseEntity.noContent().build());
                    }
                    if (status.value() == 404 || status.value() == 204) { // pas de tuile ici : rien à afficher
                        return resp.releaseBody().thenReturn(ResponseEntity.<byte[]>status(status).build());
                    }
                    return resp.bodyToMono(String.class).defaultIfEmpty("")
                            .doOnNext(body -> noteFailure(tilesPausedUntil, "tile", status.value(),
                                    "HTTP " + status.value() + " " + abbreviate(body)))
                            .thenReturn(unavailableTile());
                })
                .timeout(CALL_TIMEOUT)
                .onErrorResume(e -> {
                    noteFailure(tilesPausedUntil, "tile", statusOf(e), e.getMessage());
                    return Mono.just(unavailableTile());
                });
    }

    // ─── Suivi de position ─────────────────────────────────────────────────────

    /** Position envoyée au suivi Yowyob ; jamais bloquant, ignoré si la carte est indisponible. */
    public Mono<Void> recordPosition(String subjectId, Double latitude, Double longitude) {
        if (subjectId == null || latitude == null || longitude == null || paused(pausedUntil)) {
            return Mono.empty();
        }
        String now = Instant.now().toString();
        return mapApiClient.recordPosition(new RecordPositionBody(subjectId, true, now, latitude, longitude, now, 10.0))
                .timeout(CALL_TIMEOUT)
                .onErrorResume(e -> {
                    noteFailure(pausedUntil, "tracking", statusOf(e), detailOf(e));
                    return Mono.empty();
                });
    }

    /** Durée ISO-8601 (ex. "PT12M30S") ou nombre de secondes. */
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

    // ─── Outils ────────────────────────────────────────────────────────────────

    private <T> Mono<T> call(String operation, Supplier<Mono<JsonNode>> request, TypeReference<T> type) {
        if (paused(pausedUntil)) {
            return Mono.error(new MapUnavailableException());
        }
        return Mono.defer(request)
                .timeout(CALL_TIMEOUT)
                .flatMap(body -> Mono.justOrEmpty(convert(unwrap(body), type)))
                .onErrorMap(e -> !(e instanceof MapUnavailableException), e -> {
                    noteFailure(pausedUntil, operation, statusOf(e), detailOf(e));
                    return new MapUnavailableException();
                });
    }

    /** Réponse nue ou enveloppe {success, data, message} de la passerelle Yowyob. */
    static JsonNode unwrap(JsonNode body) {
        if (body != null && body.isObject() && body.has("success") && body.has("data")) {
            if (!body.path("success").asBoolean(true)) {
                throw new IllegalStateException("Yowyob Maps : " + body.path("message").asText("requête refusée"));
            }
            return body.get("data");
        }
        return body;
    }

    private <T> T convert(JsonNode node, TypeReference<T> type) {
        return node == null || node.isNull() || node.isMissingNode() ? null : objectMapper.convertValue(node, type);
    }

    private static boolean paused(AtomicReference<Instant> until) {
        return Instant.now().isBefore(until.get());
    }

    /** Message d'erreur avec la réponse de Yowyob Maps (errorCode, message) quand il y en a une. */
    private static String detailOf(Throwable e) {
        if (e instanceof WebClientResponseException w) {
            return w.getStatusCode().value() + " " + abbreviate(w.getResponseBodyAsString());
        }
        return e.getMessage();
    }

    private static String abbreviate(String body) {
        if (body == null) return "";
        String flat = body.replaceAll("\\s+", " ").strip();
        return flat.length() > 300 ? flat.substring(0, 300) + "…" : flat;
    }

    /** Refus de l'application, panne ou délai dépassé : pause d'une minute (une seule trace par pause). */
    private void noteFailure(AtomicReference<Instant> pause, String operation, int status, String detail) {
        boolean platformDown = status == 401 || status == 403 || status == 0 || status >= 500;
        if (!platformDown) {
            log.warn("Yowyob Maps {} refusé ({}) : {}", operation, status, detail);
            return;
        }
        Instant now = Instant.now();
        Instant previous = pause.getAndUpdate(until -> until.isAfter(now) ? until : now.plus(PAUSE_AFTER_FAILURE));
        if (!previous.isAfter(now)) {
            if (status == 401 || status == 403) {
                log.error("❌ Yowyob Maps refuse RidnGo ({}, HTTP {}) : {} — nouvel essai dans {} s. Vérifier "
                        + "l'application cliente (identifiants, service LOCATION_MAPS, espace).", operation, status,
                        detail, PAUSE_AFTER_FAILURE.toSeconds());
            } else {
                log.warn("Yowyob Maps en échec ({} : {}) : nouvel essai dans {} s.", operation, detail,
                        PAUSE_AFTER_FAILURE.toSeconds());
            }
        }
    }

    /** Statut HTTP de l'échec ; 0 = pas de réponse (réseau, délai dépassé). */
    private static int statusOf(Throwable e) {
        if (e instanceof WebClientResponseException w) return w.getStatusCode().value();
        if (e instanceof WebClientRequestException || e instanceof TimeoutException) return 0;
        return -1;
    }

    private static List<SearchSuggestion> locatedSuggestions(List<SearchSuggestion> suggestions) {
        return suggestions.stream()
                .filter(Objects::nonNull)
                .filter(s -> s.location() != null && s.location().lat() != null && s.location().lon() != null)
                .toList();
    }

    private static String modeOf(String mode) {
        String m = mode == null || mode.isBlank() ? "CAR" : mode.toUpperCase(Locale.ROOT);
        if (!MODES.contains(m)) {
            throw new IllegalArgumentException("Mode de déplacement inconnu : " + mode);
        }
        return m;
    }

    private static boolean validTile(String tileSetId, int z, int x, int y) {
        if (tileSetId == null || !TILE_SET_ID.matcher(tileSetId).matches() || z < 0 || z > 22) return false;
        long max = 1L << z;
        return x >= 0 && y >= 0 && x < max && y < max;
    }

    private static ResponseEntity<byte[]> unavailableTile() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
}
