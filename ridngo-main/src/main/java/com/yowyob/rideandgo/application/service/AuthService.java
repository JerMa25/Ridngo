package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.application.utils.Pkce;
import com.yowyob.rideandgo.domain.exception.AuthenticationFailedException;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.PendingSsoLogin;
import com.yowyob.rideandgo.domain.model.Role;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import com.yowyob.rideandgo.domain.model.enums.RoleType;
import com.yowyob.rideandgo.domain.ports.in.AuthUseCase;
import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import com.yowyob.rideandgo.domain.ports.out.AuthPort.AuthResponse;
import com.yowyob.rideandgo.domain.ports.out.AuthPort.KernelSession;
import com.yowyob.rideandgo.domain.ports.out.DriverRepositoryPort;
import com.yowyob.rideandgo.domain.ports.out.ExternalUserPort;
import com.yowyob.rideandgo.domain.ports.out.SessionContextPort;
import com.yowyob.rideandgo.domain.ports.out.SsoLoginStorePort;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Connexion et inscription RidnGo par YowAuth (Yowyob One ID), sans formulaire ni compte de service :
 * <ul>
 * <li>les boutons Connexion / Inscription des fronts envoient l'utilisateur sur YowAuth (code d'autorisation +
 * PKCE, vérificateur gardé ici) ; YowAuth fait mot de passe, MFA, vérification de l'email ;</li>
 * <li>à l'inscription, le front fait d'abord choisir passager ou chauffeur : ce rôle est gardé avec la connexion
 * en cours et posé sur le compte RidnGo au retour. Les rôles RidnGo vivent dans la base RidnGo, jamais au
 * Kernel ;</li>
 * <li>au retour, l'espace Kernel de l'utilisateur est préparé avec son token : organisation par défaut du compte
 * si le Kernel lui en a donné une, sinon organisation freelance créée pour lui (KernelSpaceService).</li>
 * </ul>
 */
@Slf4j
@Service
public class AuthService implements AuthUseCase {

    private static final Set<String> PROMPTS = Set.of("login", "create");

    private final AuthPort authPort;
    private final SsoLoginStorePort ssoLogins;
    private final DriverRepositoryPort driverRepositoryPort;
    private final UserRepositoryPort userRepositoryPort;
    private final ExternalUserPort externalUserPort;
    private final KernelSpaceService kernelSpaceService;
    private final SessionContextPort sessionContext;
    private final String tenantId;
    private final Set<String> redirectUris;
    private final Duration pendingTtl;
    private final Duration provisioningTimeout;

    // Emails promus admin à la connexion (ADMIN_EMAILS="a@x.com,b@y.com")
    @Value("${application.admin.emails:}")
    private List<String> adminEmails = List.of();

    public AuthService(AuthPort authPort,
            SsoLoginStorePort ssoLogins,
            DriverRepositoryPort driverRepositoryPort,
            UserRepositoryPort userRepositoryPort,
            ExternalUserPort externalUserPort,
            KernelSpaceService kernelSpaceService,
            SessionContextPort sessionContext,
            @Value("${application.kernel.tenant-id}") String tenantId,
            @Value("${application.sso.redirect-uris}") List<String> redirectUris,
            @Value("${application.sso.pending-ttl:10m}") Duration pendingTtl,
            @Value("${application.kernel.space.provisioning-timeout:30s}") Duration provisioningTimeout) {
        this.authPort = authPort;
        this.ssoLogins = ssoLogins;
        this.driverRepositoryPort = driverRepositoryPort;
        this.userRepositoryPort = userRepositoryPort;
        this.externalUserPort = externalUserPort;
        this.kernelSpaceService = kernelSpaceService;
        this.sessionContext = sessionContext;
        this.tenantId = tenantId;
        this.redirectUris = redirectUris.stream().map(String::trim).filter(u -> !u.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.pendingTtl = pendingTtl;
        this.provisioningTimeout = provisioningTimeout;
    }

    // ─── Parcours YowAuth ─────────────────────────────────────────────────────

    @Override
    public Mono<SsoStart> startSso(String redirectUri, String prompt, RoleType role) {
        String uri = redirectUri == null ? "" : redirectUri.trim();
        if (!redirectUris.contains(uri)) {
            log.warn("⛔ Adresse de retour SSO non autorisée : {}", uri);
            return Mono.error(new IllegalArgumentException("Adresse de retour non autorisée pour la connexion Yowyob."));
        }
        String mode = prompt == null || prompt.isBlank() ? null : prompt.trim().toLowerCase(Locale.ROOT);
        if (mode != null && !PROMPTS.contains(mode)) {
            return Mono.error(new IllegalArgumentException("Mode de connexion inconnu : " + prompt));
        }
        String verifier = Pkce.newVerifier();
        String state = Pkce.newState();
        // le rôle admin ne s'obtient jamais par l'inscription (seulement par application.admin.emails)
        RoleType requested = role == RoleType.RIDE_AND_GO_ADMIN ? null : role;
        return ssoLogins.save(new PendingSsoLogin(state, verifier, uri, requested, Instant.now()), pendingTtl)
                .thenReturn(new SsoStart(authPort.authorizeUrl(uri, state, Pkce.challengeOf(verifier), mode), state));
    }

    @Override
    public Mono<AuthResponse> completeSso(String state, String code) {
        if (state == null || state.isBlank() || code == null || code.isBlank()) {
            return Mono.error(new IllegalArgumentException("Retour de connexion invalide : recommencez."));
        }
        return ssoLogins.take(state.trim())
                .switchIfEmpty(Mono.error(new AuthenticationFailedException(
                        "Connexion expirée ou déjà utilisée : recommencez la connexion.")))
                .flatMap(login -> authPort.exchangeCode(code.trim(), login.codeVerifier(), login.redirectUri())
                        .flatMap(session -> openSession(session, login.requestedRole())));
    }

    /** Le refresh complète aussi l'espace Kernel s'il ne l'est pas encore (Kernel indisponible à la connexion...). */
    @Override
    public Mono<AuthResponse> refreshToken(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return Mono.error(new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter."));
        }
        return authPort.refreshToken(refreshToken).flatMap(session -> openSession(session, null));
    }

    /**
     * Révoque la session Kernel (sans bloquer la déconnexion si le Kernel refuse) et rend l'URL de déconnexion
     * de YowAuth : sans elle, le prochain clic sur « Connexion » reconnecterait la personne sans rien demander.
     */
    @Override
    public Mono<String> logout(String accessToken, String refreshToken, String returnTo) {
        Mono<Void> revoke = accessToken == null || accessToken.isBlank() ? Mono.empty()
                : authPort.logout(accessToken, refreshToken).onErrorResume(e -> {
                    log.warn("⚠️ Session Kernel non révoquée à la déconnexion : {}", e.getMessage());
                    return Mono.empty();
                });
        return revoke.then(Mono.fromSupplier(() -> authPort.logoutUrl(allowedReturn(returnTo))));
    }

    // ─── Session ──────────────────────────────────────────────────────────────

    /** Compte local + espace Kernel + rôles RidnGo, pour toute session Kernel obtenue. */
    private Mono<AuthResponse> openSession(KernelSession session, RoleType requestedRole) {
        if (session.tenantId() != null && !tenantId.equalsIgnoreCase(session.tenantId())) {
            log.warn("⛔ Connexion de {} dans le tenant {} (attendu : {})", session.userId(), session.tenantId(),
                    tenantId);
            return Mono.error(new AuthenticationFailedException(
                    "RidnGo utilise votre espace personnel Yowyob : choisissez-le sur Yowyob One ID puis reconnectez-vous."));
        }
        return ensureLocalUser(session, requestedRole)
                .flatMap(hasAccount -> hasAccount
                        ? prepareKernelSpace(session).flatMap(this::withLocalRoles)
                        // compte Yowyob inconnu de RidnGo, sans rôle choisi : le front demande passager ou chauffeur
                        : Mono.just(response(session, List.of())));
    }

    /**
     * Rôle choisi par un compte Yowyob qui se connecte à RidnGo pour la première fois (roles vide au retour de
     * YowAuth). Le refresh token prouve l'identité ; le compte est créé avec ce rôle, puis la session est rouverte
     * comme à une connexion (espace Kernel, rôles RidnGo). Un compte existant garde ses rôles (le rôle chauffeur
     * s'ajoute comme par « devenir chauffeur »).
     */
    @Override
    public Mono<AuthResponse> chooseRole(String refreshToken, RoleType role) {
        if (role != RoleType.RIDE_AND_GO_PASSENGER && role != RoleType.RIDE_AND_GO_DRIVER) {
            return Mono.error(new IllegalArgumentException("Rôle à choisir : passager ou chauffeur."));
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            return Mono.error(new AuthenticationFailedException("Session expirée. Veuillez vous reconnecter."));
        }
        return authPort.refreshToken(refreshToken).flatMap(session -> openSession(session, role));
    }

    /**
     * Crée ou complète l'espace Kernel de l'utilisateur avec son token. Ne bloque jamais la connexion : en cas
     * d'attente de validation ou d'erreur Kernel, l'état est gardé et repris à la connexion suivante.
     * Une organisation créée par RidnGo n'est pas dans le jeton reçu : on le rafraîchit pour qu'il la porte.
     */
    /**
     * Espace Kernel des chauffeurs (et des passagers qui ont commencé à devenir chauffeur en demandant leur
     * organisation) : un passager reste sinon un simple utilisateur Yowyob, ni business actor ni organisation.
     */
    private Mono<KernelSession> prepareKernelSpace(KernelSession session) {
        return userRepositoryPort.findUserById(session.userId())
                .filterWhen(user -> hasRole(user, RoleType.RIDE_AND_GO_DRIVER) ? Mono.just(true)
                        : kernelSpaceService.getSpace(session.userId())
                                .map(space -> space.status() != KernelSpaceStatus.NOT_STARTED))
                .flatMap(driver -> prepareDriverSpace(session))
                .defaultIfEmpty(session);
    }

    private Mono<KernelSession> prepareDriverSpace(KernelSession session) {
        return kernelSpaceService.getSpace(session.userId())
                .flatMap(before -> before.isReady() ? Mono.just(session)
                        : sessionContext.runAs(session.userId(), session.accessToken(),
                                kernelSpaceService.ensureSpace(session.userId(), session.organizationId(),
                                        session.agencyId()))
                                .timeout(provisioningTimeout)
                                .flatMap(after -> needsFreshToken(before, after, session)
                                        && session.refreshToken() != null
                                                ? authPort.refreshToken(session.refreshToken())
                                                        .onErrorResume(e -> {
                                                            log.warn("⚠️ Token non rafraîchi après création de l'espace de {} : {}",
                                                                    session.userId(), e.getMessage());
                                                            return Mono.just(session);
                                                        })
                                                : Mono.just(session)))
                .onErrorResume(e -> {
                    log.warn("⚠️ Espace Kernel de {} non préparé pendant la connexion : {}", session.userId(),
                            e.getMessage());
                    return Mono.just(session);
                });
    }

    private static boolean needsFreshToken(KernelSpace before, KernelSpace after, KernelSession session) {
        boolean changed = !Objects.equals(before.organizationId(), after.organizationId())
                || (after.isReady() && !before.isReady());
        return changed && !Objects.equals(after.organizationId(), session.organizationId());
    }

    /**
     * Premier passage d'un compte Yowyob dans RidnGo : compte local avec le rôle choisi avant l'inscription,
     * passager par défaut. Un compte existant qui revient par « devenir chauffeur » reçoit le rôle chauffeur
     * (comme le bouton du profil) ; les autres rôles d'un compte existant ne changent jamais à la connexion.
     */
    /** true si le compte RidnGo existe (ou vient d'être créé) ; false s'il attend le choix de son rôle. */
    private Mono<Boolean> ensureLocalUser(KernelSession session, RoleType requestedRole) {
        return userRepositoryPort.findUserById(session.userId())
                .flatMap(user -> requestedRole == RoleType.RIDE_AND_GO_DRIVER && !hasRole(user, requestedRole)
                        ? becomeDriver(user)
                        : Mono.just(user))
                .map(user -> true)
                .switchIfEmpty(Mono.defer(() -> roleOfNewAccount(session, requestedRole)
                        .flatMap(role -> createLocalUser(session, role).thenReturn(true))
                        .defaultIfEmpty(false)));
    }

    /** Rôle choisi avant l'inscription ; sinon admin si l'email est dans ADMIN_EMAILS ; sinon à demander. */
    private Mono<RoleType> roleOfNewAccount(KernelSession session, RoleType requestedRole) {
        if (requestedRole != null) {
            return Mono.just(requestedRole);
        }
        if (adminEmails.stream().noneMatch(e -> !e.isBlank())) {
            return Mono.empty();
        }
        return sessionContext.runAs(session.userId(), session.accessToken(),
                        externalUserPort.fetchMyProfile(session.userId()))
                .onErrorResume(e -> Mono.empty())
                .filter(profile -> isConfiguredAdmin(profile.email()))
                .map(profile -> {
                    log.info("👑 Premier passage de l'admin configuré {} : compte créé en admin", profile.email());
                    return RoleType.RIDE_AND_GO_ADMIN;
                });
    }

    private boolean isConfiguredAdmin(String email) {
        return email != null && adminEmails.stream().anyMatch(e -> e.trim().equalsIgnoreCase(email.trim()));
    }

    private Mono<User> createLocalUser(KernelSession session, RoleType requestedRole) {
        RoleType role = requestedRole == null ? RoleType.RIDE_AND_GO_PASSENGER : requestedRole;
        Set<Role> roleSet = Set.of(Role.builder().type(role).permissions(Collections.emptySet()).build());

        return sessionContext.runAs(session.userId(), session.accessToken(),
                externalUserPort.fetchMyProfile(session.userId()))
                .onErrorResume(e -> {
                    log.warn("⚠️ Profil Yowyob de {} non lu : {}", session.userId(), e.getMessage());
                    return Mono.empty();
                })
                .defaultIfEmpty(User.builder().id(session.userId()).name(session.username()).build())
                .map(u -> User.builder().id(session.userId()).name(u.name() != null ? u.name() : session.username())
                        .firstName(u.firstName()).lastName(u.lastName()).email(u.email()).telephone(u.telephone())
                        .roles(roleSet).directPermissions(Collections.emptySet()).build())
                .flatMap(userRepositoryPort::save)
                .flatMap(user -> role == RoleType.RIDE_AND_GO_DRIVER
                        ? driverRepositoryPort.createDriver(user.id()).thenReturn(user)
                        : Mono.just(user))
                .doOnSuccess(user -> log.info("👤 Compte RidnGo créé pour {} avec le rôle {}", session.userId(), role));
    }

    private Mono<User> becomeDriver(User user) {
        log.info("🚗 {} revient par l'inscription chauffeur : rôle chauffeur ajouté", user.id());
        return driverRepositoryPort.createDriver(user.id())
                .then(userRepositoryPort.addRoleToUser(user.id(), RoleType.RIDE_AND_GO_DRIVER))
                .thenReturn(user);
    }

    /** Rôles RidnGo = base RidnGo uniquement (un rôle porté par le token Kernel n'est jamais pris en compte). */
    private Mono<AuthResponse> withLocalRoles(KernelSession session) {
        return userRepositoryPort.findUserById(session.userId())
                .flatMap(this::promoteConfiguredAdmin)
                .map(user -> {
                    LinkedHashSet<String> roles = new LinkedHashSet<>();
                    if (user.roles() != null) {
                        user.roles().stream().filter(r -> r.type() != null).forEach(r -> roles.add(r.type().name()));
                    }
                    return roles.isEmpty() ? List.of(RoleType.RIDE_AND_GO_PASSENGER.name()) : List.copyOf(roles);
                })
                .defaultIfEmpty(List.of(RoleType.RIDE_AND_GO_PASSENGER.name()))
                .map(roles -> response(session, roles))
                .onErrorResume(e -> {
                    log.warn("Rôles locaux indisponibles pour {} : {}", session.userId(), e.getMessage());
                    return Mono.just(response(session, List.of()));
                });
    }

    private static AuthResponse response(KernelSession session, List<String> roles) {
        return new AuthResponse(session.userId(), session.accessToken(), session.refreshToken(), session.username(),
                roles, session.permissions() == null ? List.of() : session.permissions());
    }

    private Mono<User> promoteConfiguredAdmin(User user) {
        boolean listed = isConfiguredAdmin(user.email());
        if (!listed || hasRole(user, RoleType.RIDE_AND_GO_ADMIN)) {
            return Mono.just(user);
        }
        log.info("👑 Promoting {} to admin (application.admin.emails)", user.email());
        return userRepositoryPort.addRoleToUser(user.id(), RoleType.RIDE_AND_GO_ADMIN)
                .then(userRepositoryPort.findUserById(user.id()));
    }

    private static boolean hasRole(User user, RoleType role) {
        return user.roles() != null && user.roles().stream().anyMatch(r -> r.type() == role);
    }

    /**
     * Retour après déconnexion : seulement vers une application RidnGo déclarée (même origine qu'une adresse de
     * retour SSO) ; sinon YowAuth affiche « Vous êtes déconnecté ».
     */
    private String allowedReturn(String returnTo) {
        if (returnTo == null || returnTo.isBlank()) {
            return null;
        }
        String origin = origin(returnTo.trim());
        return origin != null && redirectUris.stream().map(AuthService::origin).anyMatch(origin::equals)
                ? returnTo.trim()
                : null;
    }

    private static String origin(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() == null || uri.getHost() == null
                    || !(uri.getScheme().equals("https") || uri.getScheme().equals("http"))) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                    + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
