package com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client;

import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Point d'échange OAuth 2.0 du Kernel (contrat SSO YowAuth) : le code d'autorisation renvoyé par le portail
 * est échangé ici, serveur à serveur, contre les jetons de l'utilisateur. Le client RidnGo s'authentifie par
 * client_id / client_secret dans le corps (client_secret_post) : le Kernel ne décode pas l'encodage URL du
 * schéma Basic, qui échouerait sur une clé contenant « + », « / » ou « = ».
 */
@HttpExchange("/oauth2")
public interface KernelOAuthApiClient {

    /**
     * Réponse 200 : access_token, token_type, expires_in, refresh_token, refresh_expires_in, scope, tenant_id,
     * organization_id, user_id. Erreurs RFC 6749 §5.2 : invalid_client (401), invalid_grant / invalid_request (400).
     */
    @PostExchange(url = "/token", contentType = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    Mono<Map<String, Object>> token(@RequestBody MultiValueMap<String, String> form);
}
