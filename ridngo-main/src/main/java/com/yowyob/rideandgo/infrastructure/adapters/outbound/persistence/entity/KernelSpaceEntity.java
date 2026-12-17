package com.yowyob.rideandgo.infrastructure.adapters.outbound.persistence.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Table("kernel_spaces")
public class KernelSpaceEntity implements Persistable<UUID> {

    /** Identifiant de l'utilisateur RidnGo (même id que le compte Kernel). */
    @Id
    @Column("user_id")
    private UUID id;

    @Column("business_actor_id")
    private UUID businessActorId;

    @Column("organization_id")
    private UUID organizationId;

    @Column("agency_id")
    private UUID agencyId;

    private String status;

    @Column("status_message")
    private String statusMessage;

    /** KernelOrganizationRequest en JSON. */
    @Column("organization_request")
    private String organizationRequest;

    @Column("updated_at")
    private LocalDateTime updatedAt;

    @Transient
    private boolean newEntity;

    @Override
    @Transient
    public boolean isNew() {
        return newEntity;
    }
}
