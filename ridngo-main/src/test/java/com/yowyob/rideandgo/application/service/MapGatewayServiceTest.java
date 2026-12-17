package com.yowyob.rideandgo.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yowyob.rideandgo.domain.exception.MapUnavailableException;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient.GeoPoint;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient.GeoPointDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MapGatewayServiceTest {

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger tileCalls = new AtomicInteger();
    private MapApiClient client;
    private MapGatewayService gateway;

    @BeforeEach
    void setUp() {
        client = mock(MapApiClient.class);
        WebClient tiles = WebClient.builder()
                .baseUrl("https://map.test")
                .exchangeFunction(request -> {
                    tileCalls.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED).build());
                })
                .build();
        gateway = new MapGatewayService(client, tiles, json);
    }

    private JsonNode node(String raw) {
        try {
            return json.readTree(raw);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static WebClientResponseException rejected() {
        return WebClientResponseException.create(401, "Unauthorized", null, null, null);
    }

    @Test
    void suggestionsAreReadInsideTheYowyobEnvelopeAndUnlocatedOnesDropped() {
        when(client.autocomplete(anyString(), any(), any())).thenReturn(Mono.just(node("""
                {"success":true,"data":[
                  {"label":"Poste centrale","address":"Yaoundé","location":{"lat":3.864,"lon":11.519},"source":"YOWYOB"},
                  {"label":"Sans position"}]}""")));

        StepVerifier.create(gateway.autocomplete("Poste", 3.8, 11.5))
                .assertNext(list -> {
                    assertThat(list).hasSize(1);
                    assertThat(list.get(0).label()).isEqualTo("Poste centrale");
                    assertThat(list.get(0).location().lat()).isEqualTo(3.864);
                })
                .verifyComplete();
    }

    @Test
    void bareResponsesAreReadToo() {
        when(client.forwardGeocode(anyString(), any(), any())).thenReturn(Mono.just(node("""
                [{"matchedAddress":"Mvan, Yaoundé","location":{"lat":3.82,"lon":11.52},"confidence":0.9}]""")));

        StepVerifier.create(gateway.forwardGeocode("Mvan", "fr", null))
                .assertNext(list -> assertThat(list).extracting(MapApiClient.GeocodeResult::matchedAddress)
                        .containsExactly("Mvan, Yaoundé"))
                .verifyComplete();
    }

    @Test
    void rejectedCredentialsPauseThePlatformInsteadOfCallingItAgain() {
        when(client.autocomplete(anyString(), any(), any())).thenReturn(Mono.error(rejected()));

        StepVerifier.create(gateway.autocomplete("Mvan", null, null)).expectNext(List.of()).verifyComplete();
        StepVerifier.create(gateway.autocomplete("Mvog", null, null)).expectNext(List.of()).verifyComplete();
        StepVerifier.create(gateway.computeRoute(List.of(new GeoPointDto(3.8, 11.5), new GeoPointDto(3.9, 11.6)), "CAR"))
                .expectError(MapUnavailableException.class)
                .verify();

        verify(client, times(1)).autocomplete(anyString(), any(), any());
        verify(client, never()).computeRoute(any());
    }

    @Test
    void unknownAddressFallsBackToCoordinates() {
        when(client.reverseGeocode(any(), any())).thenReturn(Mono.error(new RuntimeException("timeout")));

        StepVerifier.create(gateway.reverseGeocode(3.86672, 11.51667))
                .assertNext(r -> assertThat(r.nearestAddress()).isEqualTo("3.8667, 11.5167"))
                .verifyComplete();
    }

    @Test
    void routeGeometryIsDecodedWhenCorridorPointsAreMissing() {
        when(client.computeRoute(any())).thenReturn(Mono.just(node("""
                {"routes":[{"distanceMeters":1200,"duration":"PT4M","encodedGeometry":"_p~iF~ps|U_ulLnnqC_mqNvxq`@"}]}""")));

        StepVerifier.create(gateway.computeRoute(List.of(new GeoPointDto(38.5, -120.2), new GeoPointDto(43.2, -126.4)), null))
                .assertNext(p -> assertThat(p.routes().get(0).corridorPoints()).containsExactly(
                        new GeoPoint(38.5, -120.2), new GeoPoint(40.7, -120.95), new GeoPoint(43.252, -126.453)))
                .verifyComplete();
    }

    @Test
    void routeWithoutAnyResultIsUnavailable() {
        when(client.computeRoute(any())).thenReturn(Mono.just(node("{\"routes\":[]}")));

        StepVerifier.create(gateway.computeRoute(List.of(new GeoPointDto(3.8, 11.5), new GeoPointDto(3.9, 11.6)), "CAR"))
                .expectError(MapUnavailableException.class)
                .verify();
    }

    @Test
    void refusedTilesAnswer503AndPauseFurtherTileCalls() {
        StepVerifier.create(gateway.getTile("default", 13, 4357, 4027))
                .assertNext(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE))
                .verifyComplete();
        StepVerifier.create(gateway.getTile("default", 13, 4358, 4027))
                .assertNext(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE))
                .verifyComplete();

        assertThat(tileCalls).hasValue(1);
    }

    @Test
    void aFailedTileDoesNotPauseSearch() {
        when(client.autocomplete(anyString(), any(), any())).thenReturn(Mono.just(node("""
                [{"label":"Mvan","location":{"lat":3.82,"lon":11.52}}]""")));

        StepVerifier.create(gateway.getTile("basemap", 13, 4357, 4008))
                .assertNext(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE))
                .verifyComplete();
        StepVerifier.create(gateway.autocomplete("Mvan", null, null))
                .assertNext(list -> assertThat(list).hasSize(1))
                .verifyComplete();
    }

    @Test
    void vectorTilesKeepTheirContentEncoding() {
        WebClient gzipTiles = WebClient.builder()
                .baseUrl("https://map.test")
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header("Content-Type", "application/x-protobuf")
                        .header("Content-Encoding", "gzip")
                        .body("pbf")
                        .build()))
                .build();
        MapGatewayService withGzip = new MapGatewayService(client, gzipTiles, json);

        StepVerifier.create(withGzip.getTile("basemap", 13, 4357, 4008))
                .assertNext(r -> {
                    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                    assertThat(r.getHeaders().getFirst("Content-Encoding")).isEqualTo("gzip");
                    assertThat(r.getHeaders().getContentType().toString()).isEqualTo("application/x-protobuf");
                })
                .verifyComplete();
    }

    @Test
    void impossibleTilesAreRefusedWithoutCallingThePlatform() {
        for (Mono<ResponseEntity<byte[]>> tile : List.of(
                gateway.getTile("default", 2, 4, 0),
                gateway.getTile("../admin", 1, 0, 0),
                gateway.getTile("default", 30, 0, 0))) {
            StepVerifier.create(tile)
                    .assertNext(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST))
                    .verifyComplete();
        }
        assertThat(tileCalls).hasValue(0);
    }

    @Test
    void unknownTravelModeIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> gateway.computeRoute(List.of(new GeoPointDto(3.8, 11.5), new GeoPointDto(3.9, 11.6)), "ROCKET"));
    }
}
