package com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence;

import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import com.yowyob.rideandgo.domain.ports.out.KernelSpaceRepositoryPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence.entity.KernelSpaceEntity;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence.repository.KernelSpaceR2dbcRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class KernelSpaceR2dbcAdapter implements KernelSpaceRepositoryPort {

    private final KernelSpaceR2dbcRepository repository;

    @Override
    public Mono<KernelSpace> findByUserId(UUID userId) {
        return repository.findById(userId).map(KernelSpaceR2dbcAdapter::toDomain);
    }

    @Override
    public Mono<KernelSpace> save(KernelSpace space) {
        KernelSpaceEntity entity = new KernelSpaceEntity(space.userId(), space.businessActorId(),
                space.organizationId(), space.agencyId(),
                (space.status() == null ? KernelSpaceStatus.NOT_STARTED : space.status()).name(),
                space.statusMessage(), LocalDateTime.now(), false);
        return repository.existsById(space.userId())
                .flatMap(exists -> {
                    entity.setNewEntity(!exists);
                    return repository.save(entity);
                })
                .map(KernelSpaceR2dbcAdapter::toDomain);
    }

    private static KernelSpace toDomain(KernelSpaceEntity e) {
        KernelSpaceStatus status;
        try {
            status = KernelSpaceStatus.valueOf(e.getStatus());
        } catch (Exception ex) {
            status = KernelSpaceStatus.NOT_STARTED;
        }
        return KernelSpace.builder()
                .userId(e.getId())
                .businessActorId(e.getBusinessActorId())
                .organizationId(e.getOrganizationId())
                .agencyId(e.getAgencyId())
                .status(status)
                .statusMessage(e.getStatusMessage())
                .updatedAt(e.getUpdatedAt())
                .build();
    }
}
