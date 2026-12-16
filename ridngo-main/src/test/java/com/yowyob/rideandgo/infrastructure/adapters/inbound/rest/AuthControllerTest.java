package com.yowyob.rideandgo.infrastructure.adapters.inbound.rest;

import com.yowyob.rideandgo.domain.ports.in.AuthUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class AuthControllerTest {

    private final AuthController controller = new AuthController(mock(AuthUseCase.class), "ridngo://auth/callback");

    @Test
    void mobileRelayHandsCodeAndStateBackToTheApp() {
        ResponseEntity<String> page = controller.mobileCallback("abc-123", "st_1", null, null);

        assertTrue(page.getBody().contains("href=\"ridngo://auth/callback?code=abc-123&amp;state=st_1\""));
        assertTrue(page.getHeaders().getFirst("Content-Security-Policy").contains("script-src 'sha256-"));
        assertTrue(page.getHeaders().getFirst("Cache-Control").contains("no-store"));
    }

    @Test
    void mobileRelayNeverInjectsMarkup() {
        ResponseEntity<String> page = controller.mobileCallback("\"><script>alert(1)</script>", "s", null, null);

        assertFalse(page.getBody().contains("<script>alert"));
        assertTrue(page.getBody().contains("code=%22%3E%3Cscript%3Ealert%281%29%3C%2Fscript%3E"));
    }

    @Test
    void mobileRelayForwardsPortalErrors() {
        ResponseEntity<String> page = controller.mobileCallback(null, "s", "access_denied", "Annulé");

        assertTrue(page.getBody().contains("state=s&amp;error=access_denied&amp;error_description=Annul%C3%A9"));
    }
}
