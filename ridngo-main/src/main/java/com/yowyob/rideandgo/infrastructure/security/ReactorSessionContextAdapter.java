package com.yowyob.rideandgo.infrastructure.security;

import com.yowyob.rideandgo.domain.ports.out.SessionContextPort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * Place l'utilisateur (id + token Kernel) dans le contexte Reactor, comme le ferait une requête authentifiée
 * (même forme que JwtAuthenticationManager : principal = id, credentials = token). WebClientConfig y lit le
 * Bearer et l'organisation à joindre aux appels Kernel.
 */
@Component
public class ReactorSessionContextAdapter implements SessionContextPort {

    @Override
    public <T> Mono<T> runAs(UUID userId, String accessToken, Mono<T> action) {
        var authentication = new UsernamePasswordAuthenticationToken(userId.toString(), accessToken, List.of());
        return action.contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
    }
}
