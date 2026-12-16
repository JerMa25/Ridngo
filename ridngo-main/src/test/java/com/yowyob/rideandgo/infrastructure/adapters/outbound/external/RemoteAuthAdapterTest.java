package com.yowyob.rideandgo.infrastructure.adapters.outbound.external;

import com.yowyob.rideandgo.domain.ports.out.AuthPort.KernelSession;
import com.yowyob.rideandgo.domain.ports.out.CacheInvalidationPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.AuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOAuthApiClient;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class RemoteAuthAdapterTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID agencyId = UUID.randomUUID();

    private static String jwt(String payloadJson) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return b64.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + b64.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8)) + ".signature";
    }

    @Test
    void tokenResponseCarriesTheDefaultOrganizationAndAgencyOfTheAccount() {
        String token = jwt("""
                {"sub":"%s","tenantId":"t-1","organizationId":"%s","agencyId":"%s",
                 "preferredUsername":"peggy","permissions":["resources:read"]}""".formatted(userId, orgId, agencyId));

        KernelSession session = RemoteAuthAdapter.sessionOfTokenResponse(Map.of(
                "access_token", token, "refresh_token", "r1", "tenant_id", "t-1",
                "organization_id", orgId.toString(), "user_id", userId.toString()));

        assertEquals(userId, session.userId());
        assertEquals("t-1", session.tenantId());
        assertEquals(orgId, session.organizationId());
        assertEquals(agencyId, session.agencyId());
        assertEquals("peggy", session.username());
        assertEquals(List.of("resources:read"), session.permissions());
        assertEquals("r1", session.refreshToken());
    }

    @Test
    void accountWithoutOrganizationHasNeitherOrganizationNorAgency() {
        KernelSession session = RemoteAuthAdapter.sessionOfTokenResponse(Map.of(
                "access_token", jwt("{\"sub\":\"%s\",\"email\":\"p@example.com\"}".formatted(userId)),
                "user_id", userId.toString()));

        assertNull(session.organizationId());
        assertNull(session.agencyId());
        assertEquals("p@example.com", session.username());
    }

    @Test
    void agencyOfAnotherOrganizationIsIgnored() {
        String token = jwt("{\"sub\":\"%s\",\"organizationId\":\"%s\",\"agencyId\":\"%s\"}"
                .formatted(userId, UUID.randomUUID(), agencyId));

        KernelSession session = RemoteAuthAdapter.sessionOfTokenResponse(Map.of(
                "access_token", token, "user_id", userId.toString(), "organization_id", orgId.toString()));

        assertEquals(orgId, session.organizationId());
        assertNull(session.agencyId());
    }

    @Test
    void authorizeUrlFollowsTheYowAuthContract() {
        RemoteAuthAdapter adapter = new RemoteAuthAdapter(mock(AuthApiClient.class), mock(KernelOAuthApiClient.class),
                mock(CacheInvalidationPort.class), "https://auth-dev.yowyob.com/", "ridngo-app", "secret");

        String url = adapter.authorizeUrl("http://localhost:3000/auth/callback", "st", "ch", "create");

        assertEquals("https://auth-dev.yowyob.com/authorize?response_type=code&client_id=ridngo-app"
                + "&redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fauth%2Fcallback&state=st&code_challenge=ch"
                + "&code_challenge_method=S256&scope=openid&prompt=create", url);
        assertTrue(!url.contains("secret"));
        assertEquals("https://auth-dev.yowyob.com/logout?post_logout_redirect_uri=http%3A%2F%2Flocalhost%3A3000%2F",
                adapter.logoutUrl("http://localhost:3000/"));
    }
}
