package com.yowyob.rideandgo.domain.ports.in;

import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import reactor.core.publisher.Mono;

/** Connexion RidnGo par YowAuth (Yowyob One ID) : le front n'a plus ni formulaire ni mot de passe. */
public interface AuthUseCase {

    /**
     * Prépare le départ vers YowAuth. prompt : null (connexion), "login" (reconnexion forcée) ou "create"
     * (inscription) ; role : rôle choisi avant l'inscription, appliqué au retour.
     */
    Mono<SsoStart> startSso(String redirectUri, String prompt, RoleType role);

    /** Retour de YowAuth : échange du code, compte RidnGo, espace Kernel et rôles RidnGo. */
    Mono<AuthPort.AuthResponse> completeSso(String state, String code);

    Mono<AuthPort.AuthResponse> refreshToken(String refreshToken);

    /** Révoque la session Kernel et rend l'URL de déconnexion du portail YowAuth. */
    Mono<String> logout(String accessToken, String refreshToken, String returnTo);

    /** state : à garder par le front et à comparer au state du retour (protection contre la falsification). */
    record SsoStart(String authorizeUrl, String state) {
    }
}
