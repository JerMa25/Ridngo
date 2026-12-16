package com.yowyob.rideandgo.infrastructure.adapters.outbound.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yowyob.rideandgo.domain.model.PendingSsoLogin;
import com.yowyob.rideandgo.domain.ports.out.SsoLoginStorePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

/** Connexions YowAuth en cours dans Redis : partagées entre instances, effacées à la lecture (GETDEL). */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisSsoLoginStore implements SsoLoginStorePort {

    private static final String PREFIX = "auth:sso:pending:";

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    @Override
    public Mono<Void> save(PendingSsoLogin login, Duration ttl) {
        return Mono.fromCallable(() -> objectMapper.writeValueAsString(login))
                .flatMap(json -> redis.opsForValue().set(PREFIX + login.state(), json, ttl))
                .flatMap(saved -> saved ? Mono.<Void>empty()
                        : Mono.error(new IllegalStateException("Connexion momentanément indisponible : réessayez.")));
    }

    @Override
    public Mono<PendingSsoLogin> take(String state) {
        return redis.opsForValue().getAndDelete(PREFIX + state)
                .flatMap(json -> {
                    try {
                        return Mono.just(objectMapper.readValue(json, PendingSsoLogin.class));
                    } catch (JsonProcessingException e) {
                        log.warn("⚠️ Connexion YowAuth en cours illisible ({}) : ignorée", e.getOriginalMessage());
                        return Mono.empty();
                    }
                });
    }
}
