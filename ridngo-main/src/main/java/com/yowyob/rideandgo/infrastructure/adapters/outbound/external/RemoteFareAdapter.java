package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.yowyob.rideandgo.domain.exception.FareUnavailableException;
import com.yowyob.rideandgo.domain.ports.out.FareClientPort;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.FareRequest;
import com.yowyob.rideandgo.infrastructure.adapters.inbound.rest.dto.FareResponse;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.FareCalculatorClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.circuitbreaker.ReactiveCircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.ReactiveCircuitBreakerFactory;
import reactor.core.publisher.Mono;

/**
 * Calculateur de prix Yowyob. S'il ne répond pas, l'estimation est déclarée indisponible (503) : un prix
 * tiré au hasard, présenté comme une vraie estimation, tromperait le passager.
 */
@Slf4j
@RequiredArgsConstructor
public class RemoteFareAdapter implements FareClientPort {
    private final FareCalculatorClient client;
    private final ReactiveCircuitBreakerFactory<?, ?> cbFactory;

    @Override
    public Mono<FareResponse> caclculateFare(FareRequest request) {
        log.info("🌐 MODE REMOTE FARE : Calling external API for {} to {}", request.depart(), request.arrivee());
        ReactiveCircuitBreaker rcb = cbFactory.create("fare-calculator-service");

        return rcb.run(
                client.calculateFare(request),
                throwable -> {
                    log.warn("🚨 Calculateur de prix injoignable : estimation indisponible ({})", throwable.getMessage());
                    return Mono.error(new FareUnavailableException());
                }
        );
    }
}