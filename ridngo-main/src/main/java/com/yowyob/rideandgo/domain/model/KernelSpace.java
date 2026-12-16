package com.yowyob.rideandgo.domain.model;

import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Espace Kernel propre à un utilisateur RidnGo : son business actor, son organisation freelance et son
 * agence, créés avec son propre token dans le tenant par défaut du Kernel. Les identifiants sont gardés
 * en base pour accompagner chaque appel Kernel fait pour cet utilisateur (X-Organization-Id, agencyId).
 */
@Builder(toBuilder = true)
public record KernelSpace(
        UUID userId,
        UUID businessActorId,
        UUID organizationId,
        UUID agencyId,
        KernelSpaceStatus status,
        String statusMessage,
        LocalDateTime updatedAt) {

    public static KernelSpace notStarted(UUID userId) {
        return KernelSpace.builder().userId(userId).status(KernelSpaceStatus.NOT_STARTED).build();
    }

    public boolean isReady() {
        return status == KernelSpaceStatus.READY && organizationId != null && agencyId != null;
    }

    /** Message affiché à l'utilisateur tant que son espace n'est pas utilisable. */
    public String explain() {
        String detail = statusMessage == null || statusMessage.isBlank() ? "" : " " + statusMessage;
        return switch (status == null ? KernelSpaceStatus.NOT_STARTED : status) {
            case READY -> "Votre espace Yowyob est prêt.";
            case PENDING_APPROVAL -> "Votre espace Yowyob est en attente de validation." + detail;
            case ERROR -> "Votre espace Yowyob n'a pas pu être finalisé." + detail
                    + " Une nouvelle tentative aura lieu à votre prochaine connexion.";
            case NOT_STARTED -> "Votre espace Yowyob n'est pas encore créé : reconnectez-vous pour le finaliser.";
        };
    }
}
