package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Mode application.auth.mode=fake (développement sans Kernel) : le « portail » renvoie directement sur
 * l'adresse de retour avec un code factice, échangé contre une session d'un utilisateur de test fixe.
 */
@Slf4j
public class FakeAuthAdapter implements AuthPort {

    private static final UUID FAKE_USER = UUID.nameUUIDFromBytes("ridngo-fake-user".getBytes(StandardCharsets.UTF_8));

    @Override
    public String authorizeUrl(String redirectUri, String state, String codeChallenge, String prompt) {
        log.info("🛠 MODE FAKE AUTH : retour direct sur {}", redirectUri);
        return redirectUri + (redirectUri.contains("?") ? "&" : "?") + "code=fake-code&state="
                + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }

    @Override
    public String logoutUrl(String returnTo) {
        return returnTo == null ? "/" : returnTo;
    }

    @Override
    public Mono<KernelSession> exchangeCode(String code, String codeVerifier, String redirectUri) {
        return Mono.just(session());
    }

    @Override
    public Mono<KernelSession> refreshToken(String refreshToken) {
        return Mono.just(session());
    }

    @Override
    public Mono<Void> logout(String accessToken, String refreshToken) {
        return Mono.empty();
    }

    private static KernelSession session() {
        return new KernelSession(FAKE_USER, null, null, null, "fake.jwt.token", "fake.refresh.token", "fake-user",
                List.of("*"));
    }
}
