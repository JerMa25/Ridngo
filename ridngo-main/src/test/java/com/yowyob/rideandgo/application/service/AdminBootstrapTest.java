package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.domain.model.Role;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminBootstrapTest {

    private final UserRepositoryPort users = mock(UserRepositoryPort.class);

    private static User user(String email, RoleType role) {
        return User.builder().id(UUID.randomUUID()).email(email)
                .roles(Set.of(Role.builder().type(role).build())).build();
    }

    @Test
    void promotesOnlyListedAccountsThatAreNotAdminYet() {
        User boss = user("Boss@Example.com", RoleType.RIDE_AND_GO_PASSENGER);
        User alreadyAdmin = user("chief@example.com", RoleType.RIDE_AND_GO_ADMIN);
        User other = user("someone@example.com", RoleType.RIDE_AND_GO_PASSENGER);
        when(users.findAll()).thenReturn(Flux.just(boss, alreadyAdmin, other));
        when(users.addRoleToUser(any(), any())).thenReturn(Mono.empty());

        AdminBootstrap bootstrap = new AdminBootstrap(users, List.of(" boss@example.com", "chief@example.com", ""));

        StepVerifier.create(bootstrap.promoteExistingAdmins()).expectNext(1L).verifyComplete();
        verify(users).addRoleToUser(boss.id(), RoleType.RIDE_AND_GO_ADMIN);
        verify(users, never()).addRoleToUser(alreadyAdmin.id(), RoleType.RIDE_AND_GO_ADMIN);
        verify(users, never()).addRoleToUser(other.id(), RoleType.RIDE_AND_GO_ADMIN);
    }

    @Test
    void nothingHappensWithoutConfiguredAdmins() {
        new AdminBootstrap(users, List.of()).run(null);
        verify(users, never()).findAll();
    }
}
