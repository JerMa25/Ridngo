package com.yowyob.rideandgo.domain.model;

import com.yowyob.rideandgo.domain.model.enums.RoleType;

import java.time.Instant;

/**
 * Connexion YowAuth en cours, gardée côté serveur entre le départ vers le portail et le retour du code :
 * le vérificateur PKCE ne quitte jamais le serveur, et le rôle choisi avant l'inscription (passager ou
 * chauffeur) est appliqué au compte RidnGo quand YowAuth renvoie l'utilisateur.
 *
 * @param state         valeur aléatoire envoyée au portail et renvoyée avec le code (usage unique)
 * @param codeVerifier  vérificateur PKCE (RFC 7636), présenté au Kernel à l'échange du code
 * @param redirectUri   adresse de retour déclarée au Kernel, à présenter à l'identique à l'échange
 * @param requestedRole rôle choisi avant l'inscription ; null pour une simple connexion
 */
public record PendingSsoLogin(String state, String codeVerifier, String redirectUri, RoleType requestedRole,
        Instant createdAt) {
}
