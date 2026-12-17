package com.yowyob.rideandgo.domain.model.enums;

/** Avancement de l'espace Kernel (business actor + organisation freelance + agence) d'un utilisateur. */
public enum KernelSpaceStatus {
    /** Rien n'a encore été créé (l'utilisateur ne s'est jamais connecté après vérification de son email). */
    NOT_STARTED,
    /** Chauffeur sans organisation : il doit remplir le formulaire de création d'organisation dans RidnGo. */
    NEEDS_ORGANIZATION,
    /** Business actor ou organisation créés mais en attente de validation par la gouvernance Kernel. */
    PENDING_APPROVAL,
    /** Organisation et agence prêtes : les appels Kernel de l'utilisateur portent son organisation. */
    READY,
    /** Le Kernel a refusé une étape (rejet, données invalides...) : nouvelle tentative à la prochaine connexion. */
    ERROR
}
