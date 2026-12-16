package com.yowyob.rideandgo.domain.ports.out;

import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Exécute un traitement "au nom" d'un utilisateur dont on vient d'obtenir le token (ex. juste après la
 * connexion, quand la requête HTTP entrante n'est pas encore authentifiée) : les appels Kernel faits
 * pendant ce traitement portent son Bearer et son organisation.
 */
public interface SessionContextPort {
    <T> Mono<T> runAs(UUID userId, String accessToken, Mono<T> action);
}
