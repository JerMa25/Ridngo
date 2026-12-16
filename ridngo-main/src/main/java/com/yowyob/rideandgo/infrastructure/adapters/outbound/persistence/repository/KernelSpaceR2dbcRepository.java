package com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence.repository;

import com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence.entity.KernelSpaceEntity;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;

import java.util.UUID;

public interface KernelSpaceR2dbcRepository extends ReactiveCrudRepository<KernelSpaceEntity, UUID> {
}
