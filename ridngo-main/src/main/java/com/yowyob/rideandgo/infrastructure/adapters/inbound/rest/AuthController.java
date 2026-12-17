package com.yowyob.rideandgo.infrastructure.adapters.inbound.rest;

import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.in.AuthUseCase;
import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;
import reactor.core.publisher.Mono;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Connexion RidnGo par YowAuth (Yowyob One ID) : plus de formulaire de connexion ni d'inscription.
 * <ol>
 * <li>POST /sso/start : le front reçoit l'URL du portail et un state, qu'il garde ;</li>
 * <li>le portail renvoie l'utilisateur sur l'adresse de retour avec code + state ;</li>
 * <li>POST /sso/callback : le front vérifie le state puis envoie code + state ; le serveur échange le code au
 * Kernel avec la clé RidnGo et le vérificateur PKCE, qu'aucun front ne voit.</li>
 * </ol>
 * L'application mobile utilise comme adresse de retour la page relais /sso/mobile-callback (YowAuth n'accepte
 * que des adresses https), qui rend le code à l'application par son schéma (ridngo://).
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private static final int MAX_PARAM_LENGTH = 2048;
    private static final String RELAY_SCRIPT = "location.replace(document.getElementById('back').href);";
    private static final String RELAY_SCRIPT_HASH = sha256(RELAY_SCRIPT);

    private final AuthUseCase authUseCase;
    private final String mobileAppRedirect;

    public AuthController(AuthUseCase authUseCase,
            @Value("${application.sso.mobile-app-redirect:ridngo://auth/callback}") String mobileAppRedirect) {
        this.authUseCase = authUseCase;
        this.mobileAppRedirect = mobileAppRedirect;
    }

    @PostMapping("/sso/start")
    @Operation(summary = "Départ vers YowAuth : URL du portail et state à garder jusqu'au retour")
    public Mono<AuthUseCase.SsoStart> startSso(@RequestBody SsoStartRequest request) {
        return authUseCase.startSso(request.redirectUri(), request.prompt(), request.role());
    }

    @PostMapping("/sso/callback")
    @Operation(summary = "Retour de YowAuth : échange du code, compte RidnGo et rôles RidnGo")
    public Mono<AuthPort.AuthResponse> completeSso(@RequestBody SsoCallbackRequest request) {
        return authUseCase.completeSso(request.state(), request.code());
    }

    /**
     * Adresse de retour de l'application mobile : rend code et state à l'application (ridngo://auth/callback).
     * Sans état : le code ne sert qu'avec le vérificateur PKCE gardé par le serveur qui a lancé la connexion.
     */
    @GetMapping(value = "/sso/mobile-callback", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(summary = "Page relais YowAuth → application mobile")
    public ResponseEntity<String> mobileCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @RequestParam(name = "error_description", required = false) String errorDescription) {
        Map<String, String> params = new LinkedHashMap<>();
        put(params, "code", code);
        put(params, "state", state);
        put(params, "error", error);
        put(params, "error_description", errorDescription);
        String target = mobileAppRedirect + (mobileAppRedirect.contains("?") ? "&" : "?") + params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        String href = HtmlUtils.htmlEscape(target);
        String html = """
                <!DOCTYPE html>
                <html lang="fr"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Ride&amp;Go</title>
                <style>body{font-family:system-ui,sans-serif;display:grid;place-items:center;min-height:90vh;margin:0;text-align:center;color:#1f2937}
                a{display:inline-block;margin-top:16px;padding:14px 22px;border-radius:12px;background:#FF8C00;color:#fff;font-weight:800;text-decoration:none}</style>
                </head><body><main><p>Connexion Yowyob terminée.</p>
                <a id="back" href="%s">Revenir à Ride&amp;Go</a></main>
                <script>%s</script></body></html>
                """.formatted(href, RELAY_SCRIPT);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Referrer-Policy", "no-referrer")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; script-src 'sha256-" + RELAY_SCRIPT_HASH + "'")
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .body(html);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Refresh Token")
    public Mono<AuthPort.AuthResponse> refresh(@RequestBody RefreshTokenDto request) {
        return authUseCase.refreshToken(request.refreshToken());
    }

    @PostMapping("/role")
    @Operation(summary = "Premier passage d'un compte Yowyob : rôle choisi (passager ou chauffeur), puis session complète")
    public Mono<AuthPort.AuthResponse> chooseRole(@RequestBody ChooseRoleRequest request) {
        return authUseCase.chooseRole(request.refreshToken(), request.role());
    }

    @PostMapping("/logout")
    @Operation(summary = "Révoque la session Kernel ; renvoie l'URL de déconnexion de YowAuth")
    public Mono<LogoutResponse> logout(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody(required = false) LogoutRequest request) {
        String accessToken = authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                ? authorization.substring(7).trim()
                : null;
        return authUseCase.logout(accessToken,
                request == null ? null : request.refreshToken(),
                request == null ? null : request.returnTo())
                .map(LogoutResponse::new);
    }

    private static void put(Map<String, String> params, String name, String value) {
        if (value != null && !value.isBlank()) {
            params.put(name, value.length() > MAX_PARAM_LENGTH ? value.substring(0, MAX_PARAM_LENGTH) : value);
        }
    }

    private static String sha256(String text) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** prompt : null (connexion), "login" (reconnexion forcée) ou "create" (inscription). */
    public record SsoStartRequest(String redirectUri, String prompt, RoleType role) {
    }

    public record SsoCallbackRequest(String code, String state) {
    }

    public record RefreshTokenDto(String refreshToken) {
    }

    public record ChooseRoleRequest(String refreshToken, RoleType role) {
    }

    /** returnTo : page RidnGo où revenir après la déconnexion de YowAuth (web). */
    public record LogoutRequest(String refreshToken, String returnTo) {
    }

    public record LogoutResponse(String logoutUrl) {
    }
}
