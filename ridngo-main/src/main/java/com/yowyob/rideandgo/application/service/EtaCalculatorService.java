package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EtaCalculatorService {

    private final MapGatewayService mapGatewayService;
    private final TrackingCalculatorService trackingCalculatorService;

    /**
     * Calcule l'ETA (en minutes) via Yowyob Maps (/maas-api/v1/routing/route),
     * avec repli sur le calcul Haversine si le service distant est indisponible.
     */
    public Mono<Integer> calculateEta(Double startLat, Double startLon, Double endLat, Double endLon) {
        if (startLat == null || startLon == null || endLat == null || endLon == null) {
            return Mono.just(0);
        }

        List<MapApiClient.GeoPointDto> waypoints = List.of(
                new MapApiClient.GeoPointDto(startLat, startLon),
                new MapApiClient.GeoPointDto(endLat, endLon)
        );

        return mapGatewayService.computeRoute(waypoints, "CAR")
                .map(proposal -> {
                    if (proposal.routes() != null && !proposal.routes().isEmpty()) {
                        double seconds = MapGatewayService.parseDurationSeconds(proposal.routes().get(0).duration());
                        if (seconds > 0) {
                            return Math.max(1, (int) Math.ceil(seconds / 60.0));
                        }
                    }
                    return fallbackEta(startLat, startLon, endLat, endLon);
                })
                .onErrorResume(e -> {
                    log.warn("Yowyob Maps ETA fallback (Haversine): {}", e.getMessage());
                    return Mono.just(fallbackEta(startLat, startLon, endLat, endLon));
                });
    }

    private int fallbackEta(double startLat, double startLon, double endLat, double endLon) {
        double km = trackingCalculatorService.calculateDistance(startLat, startLon, endLat, endLon);
        return Math.max(1, trackingCalculatorService.calculateEtaInMinutes(km));
    }
}
