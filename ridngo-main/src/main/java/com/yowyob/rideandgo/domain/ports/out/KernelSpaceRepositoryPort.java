package com.yowyob.rideandgo.domain.ports.out;

import com.yowyob.rideandgo.domain.model.KernelSpace;
import reactor.core.publisher.Mono;

import java.util.UUID;

public interface KernelSpaceRepositoryPort {
    Mono<KernelSpace> findByUserId(UUID userId);

    Mono<KernelSpace> save(KernelSpace space);
}
