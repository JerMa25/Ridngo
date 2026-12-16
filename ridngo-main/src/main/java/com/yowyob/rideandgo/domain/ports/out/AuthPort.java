package com.yowyob.rideandgo.domain.ports.out;

import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * Connexion et inscription déléguées à YowAuth (Yowyob One ID) : RidnGo n'a plus de formulaire. Le portail
 * renvoie un code d'autorisation, échangé ici contre les jetons du Kernel (OAuth 2.0 + PKCE).
 */
public interface AuthPort {

    /** URL du portail YowAuth (GET /authorize) : prompt null (connexion), "login" ou "create" (inscription). */
    String authorizeUrl(String redirectUri, String state, String codeChallenge, String prompt);

    /** URL de déconnexion du portail YowAuth, qui renvoie ensuite sur returnTo. */
    String logoutUrl(String returnTo);

    /** POST /oauth2/token du Kernel, avec la clé de l'application RidnGo. */
    Mono<KernelSession> exchangeCode(String code, String codeVerifier, String redirectUri);

    Mono<KernelSession> refreshToken(String refreshToken);

    /** Révoque la session Kernel (jeton d'accès et de rafraîchissement). */
    Mono<Void> logout(String accessToken, String refreshToken);

    /**
     * Session Kernel de l'utilisateur. organizationId / agencyId : organisation et agence portées par le jeton
     * (organisation par défaut du compte, ou choisie sur YowAuth) ; null si le compte n'en a pas.
     */
    record KernelSession(
            UUID userId,
            String tenantId,
            UUID organizationId,
            UUID agencyId,
            String accessToken,
            String refreshToken,
            String username,
            List<String> permissions) {
    }

    /** Réponse de connexion renvoyée aux fronts RidnGo : rôles RidnGo lus dans la base RidnGo. */
    record AuthResponse(
            UUID userId,
            String accessToken,
            String refreshToken,
            String username,
            List<String> roles,
            List<String> permissions) {
    }
}
