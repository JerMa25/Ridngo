package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.yowyob.rideandgo.domain.exception.AuthenticationFailedException;
import com.yowyob.rideandgo.domain.exception.KernelClientRejectedException;
import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import com.yowyob.rideandgo.domain.ports.out.CacheInvalidationPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.AuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOAuthApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Connexion par YowAuth (Yowyob One ID), selon le contrat SSO Yowyob : OAuth 2.0 code d'autorisation + PKCE.
 * RidnGo n'a plus de formulaire : le portail fait connexion, inscription, MFA et vérification de l'email, puis
 * renvoie un code que ce service échange au Kernel avec la clé de l'application RidnGo (jamais exposée aux
 * fronts).
 *
 * Les rôles RidnGo (passager, chauffeur, admin) ne sont PAS au Kernel : ils vivent dans la base RidnGo et sont
 * ajoutés par AuthService.
 */
@Slf4j
public class RemoteAuthAdapter implements AuthPort {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AuthApiClient client;
    private final KernelOAuthApiClient oauth;
    private final CacheInvalidationPort cacheInvalidationPort;
    private final String portalUrl;
    private final String clientId;
    private final String clientSecret;

    public RemoteAuthAdapter(AuthApiClient client, KernelOAuthApiClient oauth,
            CacheInvalidationPort cacheInvalidationPort, String portalUrl, String clientId, String clientSecret) {
        this.client = client;
        this.oauth = oauth;
        this.cacheInvalidationPort = cacheInvalidationPort;
        this.portalUrl = portalUrl.endsWith("/") ? portalUrl.substring(0, portalUrl.length() - 1) : portalUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    // ─── Portail YowAuth ──────────────────────────────────────────────────────

    @Override
    public String authorizeUrl(String redirectUri, String state, String codeChallenge, String prompt) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", redirectUri);
        params.put("state", state);
        params.put("code_challenge", codeChallenge);
        params.put("code_challenge_method", "S256");
        params.put("scope", "openid");
        if (prompt != null) {
            params.put("prompt", prompt);
        }
        return portalUrl + "/authorize?" + query(params);
    }

    @Override
    public String logoutUrl(String returnTo) {
        return returnTo == null ? portalUrl + "/logout"
                : portalUrl + "/logout?" + query(Map.of("post_logout_redirect_uri", returnTo));
    }

    // ─── Jetons ───────────────────────────────────────────────────────────────

    @Override
    public Mono<KernelSession> exchangeCode(String code, String codeVerifier, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("code", code);
        form.add("redirect_uri", redirectUri);
        form.add("code_verifier", codeVerifier);
        return oauth.token(form)
                .map(RemoteAuthAdapter::sessionOfTokenResponse)
                .doOnNext(this::invalidateCache)
                .doOnNext(s -> log.info("✅ Connexion YowAuth de {} (tenant {}, organisation {})", s.userId(),
                        s.tenantId(), s.organizationId()))
                .onErrorMap(WebClientResponseException.class, RemoteAuthAdapter::tokenError);
    }

    @Override
    public Mono<KernelSession> refreshToken(String refreshToken) {
        return client.refresh(new AuthApiClient.KernelRefreshRequest(refreshToken))
                .mapNotNull(AuthApiClient.KernelRefreshEnvelope::data)
                .switchIfEmpty(Mono.error(new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter.")))
                .map(RemoteAuthAdapter::sessionOfRefresh)
                .doOnNext(this::invalidateCache)
                .onErrorResume(WebClientResponseException.class, ex -> {
                    log.warn("⚠️ Refresh Kernel refusé : {}", ex.getStatusCode());
                    return Mono.error(new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter."));
                });
    }

    @Override
    public Mono<Void> logout(String accessToken, String refreshToken) {
        return client.logout("Bearer " + accessToken, new AuthApiClient.KernelRefreshRequest(refreshToken))
                .doOnSuccess(v -> log.info("👋 Session Kernel révoquée"));
    }

    // ─── Lecture des réponses ─────────────────────────────────────────────────

    /** Réponse de POST /oauth2/token, complétée par les claims du jeton (organisation, agence, identifiant). */
    static KernelSession sessionOfTokenResponse(Map<String, Object> body) {
        String accessToken = text(body.get("access_token"));
        if (accessToken == null) {
            throw new AuthenticationFailedException("Réponse de connexion Yowyob invalide.");
        }
        JsonNode claims = claims(accessToken);
        UUID userId = uuid(firstText(text(body.get("user_id")), claim(claims, "sub")));
        if (userId == null) {
            throw new AuthenticationFailedException("Réponse de connexion Yowyob invalide.");
        }
        return session(userId, firstText(text(body.get("tenant_id")), claim(claims, "tenantId")),
                uuid(firstText(text(body.get("organization_id")), claim(claims, "organizationId"))),
                accessToken, text(body.get("refresh_token")), null, claims);
    }

    static KernelSession sessionOfRefresh(AuthApiClient.KernelSession data) {
        if (data.accessToken() == null) {
            throw new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter.");
        }
        JsonNode claims = claims(data.accessToken());
        UUID userId = uuid(firstText(data.id(), claim(claims, "sub")));
        if (userId == null) {
            throw new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter.");
        }
        KernelSession session = session(userId, firstText(data.tenantId(), claim(claims, "tenantId")),
                uuid(claim(claims, "organizationId")), data.accessToken(), data.refreshToken(),
                firstText(data.username(), data.email()), claims);
        return data.authorities() == null || data.authorities().isEmpty() ? session
                : new KernelSession(session.userId(), session.tenantId(), session.organizationId(),
                        session.agencyId(), session.accessToken(), session.refreshToken(), session.username(),
                        data.authorities());
    }

    private static KernelSession session(UUID userId, String tenantId, UUID organizationId, String accessToken,
            String refreshToken, String username, JsonNode claims) {
        // l'agence du jeton n'est retenue que si elle appartient à l'organisation retenue
        UUID agencyId = organizationId != null && organizationId.equals(uuid(claim(claims, "organizationId")))
                ? uuid(claim(claims, "agencyId"))
                : null;
        String name = firstText(username, claim(claims, "preferredUsername"), claim(claims, "email"),
                userId.toString());
        return new KernelSession(userId, tenantId, organizationId, agencyId, accessToken, refreshToken, name,
                permissions(claims));
    }

    /** Charge utile du JWT, sans vérification : le jeton vient d'être reçu du Kernel lui-même (TLS). */
    static JsonNode claims(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return MissingNode.getInstance();
            }
            return JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        } catch (Exception e) {
            return MissingNode.getInstance();
        }
    }

    private static String claim(JsonNode claims, String name) {
        JsonNode node = claims.path(name);
        return node.isValueNode() && !node.asText().isBlank() ? node.asText() : null;
    }

    private static List<String> permissions(JsonNode claims) {
        List<String> permissions = new ArrayList<>();
        claims.path("permissions").forEach(p -> {
            if (p.isTextual()) {
                permissions.add(p.asText());
            }
        });
        return permissions;
    }

    /** invalid_client = clé RidnGo refusée (configuration) ; invalid_grant = code expiré, déjà servi ou PKCE faux. */
    private static Throwable tokenError(WebClientResponseException ex) {
        String error = "";
        try {
            error = JSON.readTree(ex.getResponseBodyAsString()).path("error").asText("");
        } catch (Exception ignored) {
            // corps non JSON
        }
        if ("invalid_client".equals(error) || ex.getStatusCode().value() == 401) {
            log.error("❌ Le Kernel refuse les identifiants client de RidnGo (invalid_client sur /oauth2/token) : "
                    + "vérifier KERNEL_CLIENT_ID / KERNEL_API_KEY et le Kernel visé (application.auth.url).");
            return new KernelClientRejectedException();
        }
        if (ex.getStatusCode().is4xxClientError()) {
            log.warn("⚠️ Échange du code YowAuth refusé : {} — {}", ex.getStatusCode(), ex.getResponseBodyAsString());
            return new AuthenticationFailedException(
                    "La connexion a expiré ou a déjà été utilisée : recommencez la connexion.");
        }
        log.error("❌ Échange du code YowAuth en échec : {} — {}", ex.getStatusCode(), ex.getResponseBodyAsString());
        return new IllegalStateException("Le service de connexion Yowyob est momentanément indisponible.");
    }

    // ─── Outils ───────────────────────────────────────────────────────────────

    private void invalidateCache(KernelSession session) {
        if (session != null && session.userId() != null) {
            cacheInvalidationPort.invalidateUserCache(session.userId()).subscribe();
        }
    }

    private static String query(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    private static String firstText(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
