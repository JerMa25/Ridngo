package com.yowyob.rideandgo.domain.model;

import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Espace Kernel d'un chauffeur RidnGo (les passagers sont de simples utilisateurs Yowyob, sans espace) : son
 * business actor, l'organisation qu'il a demandée depuis RidnGo (organizationRequest, en attendant qu'elle parte
 * au Kernel) puis son organisation et son agence. Les identifiants accompagnent ses appels Kernel.
 */
@Builder(toBuilder = true)
public record KernelSpace(
        UUID userId,
        UUID businessActorId,
        UUID organizationId,
        UUID agencyId,
        KernelSpaceStatus status,
        String statusMessage,
        KernelOrganizationRequest organizationRequest,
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
            case NEEDS_ORGANIZATION -> "Créez votre organisation pour conduire avec RidnGo." + detail;
            case NOT_STARTED -> "Votre espace Yowyob n'est pas encore créé : reconnectez-vous pour le finaliser.";
        };
    }
}
