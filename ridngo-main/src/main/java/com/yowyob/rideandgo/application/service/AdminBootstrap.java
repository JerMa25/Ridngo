package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Admin RidnGo posé au déploiement : chaque email de ADMIN_EMAILS reçoit le rôle admin au démarrage si son
 * compte existe déjà dans RidnGo. Un compte qui n'existe pas encore est créé directement en admin à sa première
 * connexion Yowyob (AuthService) : les comptes vivent chez Yowyob, RidnGo ne peut pas en créer un sans lui.
 */
@Slf4j
@Component
public class AdminBootstrap implements ApplicationRunner {

    private final UserRepositoryPort users;
    private final Set<String> adminEmails;

    public AdminBootstrap(UserRepositoryPort users, @Value("${application.admin.emails:}") List<String> adminEmails) {
        this.users = users;
        this.adminEmails = adminEmails.stream()
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .filter(e -> !e.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public void run(ApplicationArguments args) {
        if (adminEmails.isEmpty()) {
            log.warn("👑 Aucun admin RidnGo configuré (ADMIN_EMAILS vide) : personne n'aura accès à l'espace admin.");
            return;
        }
        promoteExistingAdmins()
                .doOnSuccess(count -> log.info("👑 Admins RidnGo configurés : {} ; {} compte(s) promu(s) au démarrage, "
                        + "les autres le seront à leur première connexion.", adminEmails, count))
                .onErrorResume(e -> {
                    log.error("❌ Admins RidnGo non promus au démarrage : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();
    }

    Mono<Long> promoteExistingAdmins() {
        return users.findAll()
                .filter(user -> user.email() != null
                        && adminEmails.contains(user.email().trim().toLowerCase(Locale.ROOT)))
                .filter(user -> !isAdmin(user))
                .concatMap(user -> users.addRoleToUser(user.id(), RoleType.RIDE_AND_GO_ADMIN)
                        .doOnSuccess(v -> log.info("👑 {} promu admin RidnGo", user.email()))
                        .thenReturn(user))
                .count();
    }

    private static boolean isAdmin(User user) {
        return user.roles() != null && user.roles().stream().anyMatch(r -> r.type() == RoleType.RIDE_AND_GO_ADMIN);
    }
}
