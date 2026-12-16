package com.yowyob.rideandgo.domain.ports.out;

import com.yowyob.rideandgo.domain.model.PendingSsoLogin;
import reactor.core.publisher.Mono;

import java.time.Duration;

/** Connexions YowAuth en cours, retrouvées par leur state. */
public interface SsoLoginStorePort {

    Mono<Void> save(PendingSsoLogin login, Duration ttl);

    /** Rend la connexion et l'efface : un state ne sert qu'une fois. Vide si inconnu ou expiré. */
    Mono<PendingSsoLogin> take(String state);
}
