package com.yowyob.rideandgo.application.utils;

import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

/**
 * Lance une tâche sans la faire attendre par la requête (ex. notifications), en lui transmettant le contexte
 * Reactor courant : l'utilisateur connecté, donc son token et son organisation Kernel. Un simple
 * .subscribe() perdait ce contexte (la tâche partait sans Bearer ni X-Organization-Id).
 */
@Slf4j
public final class Background {

    private Background() {
    }

    public static Mono<Void> run(Mono<?> task) {
        return Mono.deferContextual(context -> {
            task.contextWrite(context).subscribe(
                    ignored -> {
                    },
                    error -> log.warn("⚠️ Tâche de fond en échec : {}", error.getMessage()));
            return Mono.empty();
        });
    }
}
