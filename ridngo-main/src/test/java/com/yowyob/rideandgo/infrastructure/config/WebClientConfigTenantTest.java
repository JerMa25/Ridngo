package com.yowyob.rideandgo.infrastructure.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** Le tenant envoyé au Kernel est celui du jeton de l'utilisateur. */
class WebClientConfigTenantTest {

    private static String jwt(String payload) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return b64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + b64.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    @Test
    void readsTheTenantOfTheUserToken() {
        assertEquals("22222222-2222-2222-2222-222222222222",
                WebClientConfig.tenantOf(jwt("{\"sub\":\"u\",\"tenantId\":\"22222222-2222-2222-2222-222222222222\"}")));
    }

    @Test
    void noTenantWhenTheTokenHasNone() {
        assertNull(WebClientConfig.tenantOf(jwt("{\"sub\":\"u\"}")));
        assertNull(WebClientConfig.tenantOf("pas-un-jwt"));
    }
}
