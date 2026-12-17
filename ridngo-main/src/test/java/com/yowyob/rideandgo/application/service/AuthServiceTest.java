package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.application.utils.Pkce;
import com.yowyob.rideandgo.domain.exception.AuthenticationFailedException;
import com.yowyob.rideandgo.domain.model.Driver;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.PendingSsoLogin;
import com.yowyob.rideandgo.domain.model.Role;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import com.yowyob.rideandgo.domain.ports.out.AuthPort.KernelSession;
import com.yowyob.rideandgo.domain.ports.out.DriverRepositoryPort;
import com.yowyob.rideandgo.domain.ports.out.ExternalUserPort;
import com.yowyob.rideandgo.domain.ports.out.SessionContextPort;
import com.yowyob.rideandgo.domain.ports.out.SsoLoginStorePort;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String WEB_CALLBACK = "http://localhost:3000/auth/callback";
    private static final String MOBILE_RELAY = "https://api.example.com/api/v1/auth/sso/mobile-callback";

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID agencyId = UUID.randomUUID();

    private final AuthPort authPort = mock(AuthPort.class);
    private final InMemoryLogins logins = new InMemoryLogins();
    private final DriverRepositoryPort drivers = mock(DriverRepositoryPort.class);
    private final UserRepositoryPort users = mock(UserRepositoryPort.class);
    private final ExternalUserPort externalUsers = mock(ExternalUserPort.class);
    private final KernelSpaceService spaces = mock(KernelSpaceService.class);
    private final SessionContextPort sessionContext = mock(SessionContextPort.class);
    private AuthService service;

    /** Session Kernel : le Kernel ne porte aucun rôle RidnGo, seulement ses propres permissions. */
    private KernelSession kernelSession(String token, UUID organization) {
        return new KernelSession(userId, TENANT, organization, organization == null ? null : agencyId, token,
                "refresh-" + token, "peggy", List.of("rides:read"));
    }

    private static User withRoles(UUID id, RoleType... roles) {
        return User.builder().id(id).name("peggy").email("peggy@example.com")
                .roles(Set.copyOf(Arrays.stream(roles).map(r -> Role.builder().type(r).build()).toList()))
                .build();
    }

    private KernelSpace readySpace() {
        return KernelSpace.builder().userId(userId).organizationId(orgId).agencyId(agencyId)
                .status(KernelSpaceStatus.READY).build();
    }

    /** Connexion commencée (comme après POST /sso/start) avec le rôle choisi avant l'inscription. */
    private String pendingLogin(RoleType role) {
        String state = Pkce.newState();
        logins.save(new PendingSsoLogin(state, "verifier-" + state, WEB_CALLBACK, role, Instant.now()),
                Duration.ofMinutes(10)).block();
        return state;
    }

    @BeforeEach
    void setUp() {
        service = new AuthService(authPort, logins, drivers, users, externalUsers, spaces, sessionContext,
                List.of(WEB_CALLBACK, MOBILE_RELAY), Duration.ofMinutes(10), Duration.ofSeconds(5));
        when(sessionContext.runAs(any(), any(), any())).thenAnswer(inv -> inv.getArgument(2));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(readySpace()));
        when(users.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        when(users.addRoleToUser(any(), any())).thenReturn(Mono.empty());
        when(drivers.createDriver(any())).thenReturn(Mono.just(Driver.builder().id(userId).build()));
        when(externalUsers.fetchMyProfile(userId)).thenReturn(Mono.just(User.builder().id(userId).name("peggy")
                .firstName("Peggy").lastName("N.").email("peggy@example.com").build()));
        when(authPort.authorizeUrl(anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "https://auth.example.com/authorize?state=" + inv.getArgument(1));
    }

    // ─── Départ vers YowAuth ──────────────────────────────────────────────────

    @Test
    void startKeepsVerifierAndChosenRoleOnTheServer() {
        StepVerifier.create(service.startSso(WEB_CALLBACK, "create", RoleType.RIDE_AND_GO_DRIVER))
                .assertNext(start -> {
                    PendingSsoLogin kept = logins.peek(start.state());
                    assertEquals(RoleType.RIDE_AND_GO_DRIVER, kept.requestedRole());
                    assertEquals(WEB_CALLBACK, kept.redirectUri());
                    assertTrue(start.authorizeUrl().contains(start.state()));
                    verify(authPort).authorizeUrl(WEB_CALLBACK, start.state(), Pkce.challengeOf(kept.codeVerifier()),
                            "create");
                })
                .verifyComplete();
    }

    @Test
    void startRefusesAnUndeclaredReturnAddress() {
        StepVerifier.create(service.startSso("https://evil.example.com/auth/callback", null, null))
                .expectError(IllegalArgumentException.class)
                .verify();
        assertTrue(logins.isEmpty());
    }

    @Test
    void adminRoleCanNeverBeRequestedAtSignUp() {
        StepVerifier.create(service.startSso(MOBILE_RELAY, "create", RoleType.RIDE_AND_GO_ADMIN))
                .assertNext(start -> assertNull(logins.peek(start.state()).requestedRole()))
                .verifyComplete();
    }

    // ─── Retour de YowAuth ────────────────────────────────────────────────────

    @Test
    void signUpAsDriverCreatesTheDriverAccount() {
        String state = pendingLogin(RoleType.RIDE_AND_GO_DRIVER);
        when(authPort.exchangeCode("code-1", "verifier-" + state, WEB_CALLBACK))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId))
                .thenReturn(Mono.empty(), Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> {
                    assertEquals(List.of("RIDE_AND_GO_DRIVER"), res.roles());
                    assertEquals("t1", res.accessToken());
                })
                .verifyComplete();

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertEquals("Peggy", saved.getValue().firstName());
        assertEquals(Set.of(RoleType.RIDE_AND_GO_DRIVER),
                Set.copyOf(saved.getValue().roles().stream().map(Role::type).toList()));
        verify(drivers).createDriver(userId);
    }

    @Test
    void plainLoginOfANewYowyobAccountAsksForItsRole() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId)).thenReturn(Mono.empty());

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> {
                    assertTrue(res.roles().isEmpty());
                    assertEquals("refresh-t1", res.refreshToken());
                })
                .verifyComplete();

        verify(users, never()).save(any());
        verify(spaces, never()).ensureSpace(any(), any(), any());
    }

    @Test
    void chosenRoleCreatesTheAccountAndOpensTheSession() {
        when(authPort.refreshToken("refresh-t1")).thenReturn(Mono.just(kernelSession("t2", orgId)));
        when(users.findUserById(userId))
                .thenReturn(Mono.empty(), Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));

        StepVerifier.create(service.chooseRole("refresh-t1", RoleType.RIDE_AND_GO_DRIVER))
                .assertNext(res -> {
                    assertEquals(List.of("RIDE_AND_GO_DRIVER"), res.roles());
                    assertEquals("t2", res.accessToken());
                })
                .verifyComplete();

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertEquals(Set.of(RoleType.RIDE_AND_GO_DRIVER),
                Set.copyOf(saved.getValue().roles().stream().map(Role::type).toList()));
        verify(drivers).createDriver(userId);
    }

    @Test
    void adminRoleCanNeverBeChosen() {
        StepVerifier.create(service.chooseRole("refresh-t1", RoleType.RIDE_AND_GO_ADMIN))
                .expectError(IllegalArgumentException.class)
                .verify();
        verify(authPort, never()).refreshToken(any());
    }

    @Test
    void configuredAdminIsCreatedAsAdminOnFirstLogin() {
        ReflectionTestUtils.setField(service, "adminEmails", List.of("boss@example.com", "peggy@example.com"));
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId))
                .thenReturn(Mono.empty(), Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_ADMIN)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertEquals(List.of("RIDE_AND_GO_ADMIN"), res.roles()))
                .verifyComplete();

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertEquals(Set.of(RoleType.RIDE_AND_GO_ADMIN),
                Set.copyOf(saved.getValue().roles().stream().map(Role::type).toList()));
    }

    @Test
    void existingPassengerComingBackThroughDriverSignUpBecomesDriver() {
        String state = pendingLogin(RoleType.RIDE_AND_GO_DRIVER);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId)).thenReturn(
                Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_PASSENGER)),
                Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_PASSENGER, RoleType.RIDE_AND_GO_DRIVER)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertTrue(res.roles().contains("RIDE_AND_GO_DRIVER")))
                .verifyComplete();

        verify(drivers).createDriver(userId);
        verify(users).addRoleToUser(userId, RoleType.RIDE_AND_GO_DRIVER);
        verify(users, never()).save(any());
    }

    @Test
    void existingAccountKeepsItsRolesOnPlainLogin() {
        String state = pendingLogin(RoleType.RIDE_AND_GO_PASSENGER);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertEquals(List.of("RIDE_AND_GO_DRIVER"), res.roles()))
                .verifyComplete();
        verify(users, never()).addRoleToUser(any(), any());
    }

    @Test
    void aStateOnlyWorksOnce() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_PASSENGER)));

        StepVerifier.create(service.completeSso(state, "code-1")).expectNextCount(1).verifyComplete();
        StepVerifier.create(service.completeSso(state, "code-1"))
                .expectError(AuthenticationFailedException.class)
                .verify();
        verify(authPort, times(1)).exchangeCode(anyString(), anyString(), anyString());
    }

    @Test
    void unknownStateNeverReachesTheKernel() {
        StepVerifier.create(service.completeSso("forged-state", "code-1"))
                .expectError(AuthenticationFailedException.class)
                .verify();
        verify(authPort, never()).exchangeCode(anyString(), anyString(), anyString());
    }

    @Test
    void aUserOfAnotherTenantIsAccepted() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString())).thenReturn(Mono.just(new KernelSession(
                userId, "22222222-2222-2222-2222-222222222222", null, null, "t1", "r1", "peggy", List.of())));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_PASSENGER)));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(KernelSpace.notStarted(userId)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(response -> assertEquals(List.of("RIDE_AND_GO_PASSENGER"), response.roles()))
                .verifyComplete();
    }

    // ─── Espace Kernel ────────────────────────────────────────────────────────

    @Test
    void aPassengerIsAPlainYowyobUserWithoutKernelSpace() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", null)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_PASSENGER)));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(KernelSpace.notStarted(userId)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertEquals(List.of("RIDE_AND_GO_PASSENGER"), res.roles()))
                .verifyComplete();
        verify(spaces, never()).ensureSpace(any(), any(), any());
    }

    @Test
    void kernelDefaultOrganizationIsAdoptedWithoutRefreshingTheToken() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", orgId)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(KernelSpace.notStarted(userId)));
        when(spaces.ensureSpace(userId, orgId, agencyId)).thenReturn(Mono.just(readySpace()));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertEquals("t1", res.accessToken()))
                .verifyComplete();
        verify(spaces).ensureSpace(userId, orgId, agencyId);
        verify(authPort, never()).refreshToken(any());
    }

    @Test
    void organizationCreatedByRidngoRefreshesTheToken() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", null)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(KernelSpace.notStarted(userId)));
        when(spaces.ensureSpace(eq(userId), isNull(), isNull())).thenReturn(Mono.just(readySpace()));
        when(authPort.refreshToken("refresh-t1")).thenReturn(Mono.just(kernelSession("t2", orgId)));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> {
                    assertEquals("t2", res.accessToken());
                    assertEquals(List.of("RIDE_AND_GO_DRIVER"), res.roles());
                })
                .verifyComplete();
    }

    @Test
    void kernelSpaceFailureNeverBlocksLogin() {
        String state = pendingLogin(null);
        when(authPort.exchangeCode(eq("code-1"), anyString(), anyString()))
                .thenReturn(Mono.just(kernelSession("t1", null)));
        when(users.findUserById(userId)).thenReturn(Mono.just(withRoles(userId, RoleType.RIDE_AND_GO_DRIVER)));
        when(spaces.getSpace(userId)).thenReturn(Mono.just(KernelSpace.notStarted(userId)));
        when(spaces.ensureSpace(eq(userId), any(), any())).thenReturn(Mono.error(new IllegalStateException("KO")));

        StepVerifier.create(service.completeSso(state, "code-1"))
                .assertNext(res -> assertEquals("t1", res.accessToken()))
                .verifyComplete();
        verify(authPort, never()).refreshToken(any());
    }

    // ─── Déconnexion ──────────────────────────────────────────────────────────

    @Test
    void logoutRevokesTheSessionAndOnlyReturnsToRidngo() {
        when(authPort.logout("t1", "r1")).thenReturn(Mono.empty());
        when(authPort.logoutUrl(any())).thenAnswer(inv -> "https://auth.example.com/logout?to=" + inv.getArgument(0));

        StepVerifier.create(service.logout("t1", "r1", "http://localhost:3000/"))
                .assertNext(url -> assertEquals("https://auth.example.com/logout?to=http://localhost:3000/", url))
                .verifyComplete();
        StepVerifier.create(service.logout("t1", "r1", "https://evil.example.com/"))
                .assertNext(url -> assertEquals("https://auth.example.com/logout?to=null", url))
                .verifyComplete();
        verify(authPort, times(2)).logout("t1", "r1");
    }

    @Test
    void kernelRefusingTheRevocationDoesNotBlockLogout() {
        when(authPort.logout("t1", "r1")).thenReturn(Mono.error(new IllegalStateException("401")));
        when(authPort.logoutUrl(any())).thenReturn("https://auth.example.com/logout");

        StepVerifier.create(service.logout("t1", "r1", null))
                .expectNext("https://auth.example.com/logout")
                .verifyComplete();
    }

    /** Connexions en cours en mémoire, à usage unique comme dans Redis (GETDEL). */
    private static final class InMemoryLogins implements SsoLoginStorePort {
        private final Map<String, PendingSsoLogin> rows = new ConcurrentHashMap<>();

        @Override
        public Mono<Void> save(PendingSsoLogin login, Duration ttl) {
            rows.put(login.state(), login);
            return Mono.empty();
        }

        @Override
        public Mono<PendingSsoLogin> take(String state) {
            return Mono.justOrEmpty(rows.remove(state));
        }

        PendingSsoLogin peek(String state) {
            return rows.get(state);
        }

        boolean isEmpty() {
            return rows.isEmpty();
        }
    }
}
