package com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.annotation.PutExchange;

import reactor.core.publisher.Mono;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Client HTTP vers le Kernel Core (session, users, fichiers).
 * Base URL : application.auth.url (ex. https://kernel-core.yowyob.com/kernel-api)
 * Headers injectés par kernelAuthFilter() : X-Client-Id + X-Api-Key + X-Tenant-Id (tenant par défaut du Kernel)
 * Headers injectés par addBearerToken() : Authorization: Bearer <token de l'utilisateur connecté>
 * La connexion et l'inscription passent par YowAuth (KernelOAuthApiClient) : plus de login ni de sign-up ici.
 * Les rôles RidnGo ne sont pas attribués au Kernel : ils vivent dans la base RidnGo.
 */
@HttpExchange("/api")
public interface AuthApiClient {

        // ─── SESSION ──────────────────────────────────────────────────────────────

        /** POST /api/auth/refresh — rotation du refreshToken */
        @PostExchange("/auth/refresh")
        Mono<KernelRefreshEnvelope> refresh(@RequestBody KernelRefreshRequest request);

        /** POST /api/auth/logout — le Kernel révoque le jeton d'accès et le refreshToken. */
        @PostExchange("/auth/logout")
        Mono<Void> logout(@RequestHeader("Authorization") String authorization,
                        @RequestBody KernelRefreshRequest request);

        // ─── USERS ────────────────────────────────────────────────────────────────

        /** GET /api/users/me — profil du user connecté (nécessite Bearer) */
        @GetExchange("/users/me")
        Mono<KernelUserDetailEnvelope> getMe();

        /** GET /api/users/{id} — profil d'un user par ID (admin) */
        @GetExchange("/users/{id}")
        Mono<KernelUserDetailEnvelope> getUserById(@PathVariable String id);

        // ─── FILES (photo de profil) ──────────────────────────────────────────────

        /** POST /api/files (file-core) — dépôt multipart ; data.id sert d'avatarId. */
        @PostExchange("/files")
        Mono<KernelFileEnvelope> uploadFile(
                        @org.springframework.web.bind.annotation.RequestPart("file") org.springframework.core.io.Resource file,
                        @org.springframework.web.bind.annotation.RequestParam("documentType") String documentType,
                        @org.springframework.web.bind.annotation.RequestParam("public") boolean isPublic);

        @PutExchange("/users/me/avatar")
        Mono<Void> updateAvatar(@RequestBody KernelAvatarRequest request);

        @GetExchange("/files/{fileId}/content")
        Mono<org.springframework.http.ResponseEntity<byte[]>> fileContent(@PathVariable String fileId);

        record KernelAvatarRequest(String avatarId) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelStoredFile(String id, String contentType) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelFileEnvelope(boolean success, KernelStoredFile data, String message, String errorCode) {
        }

        // ─── ACTOR (profil self-service) ──────────────────────────────────────────

        /** PUT /api/actors/me/identity — mise à jour self-service des infos de base */
        @PutExchange("/actors/me/identity")
        Mono<KernelUserDetailEnvelope> updateMyIdentity(@RequestBody KernelUpdateIdentityRequest request);

        // =========================================================================
        // DTOs — Requêtes
        // =========================================================================

        record KernelRefreshRequest(String refreshToken) {
        }

        /**
         * PUT /actors/me/identity — nom du champ aligné sur la convention Kernel
         * confirmée (phoneNumber).
         */
        record KernelUpdateIdentityRequest(
                        String firstName,
                        String lastName,
                        String phoneNumber) {
        }

        // =========================================================================
        // DTOs — Réponses
        // =========================================================================

        /** Session Kernel (data de POST /api/auth/refresh). */
        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelSession(
                        String id, String tenantId, String actorId, String username, String email,
                        String status, String accountType, Boolean emailVerified,
                        String accessToken, String refreshToken, String tokenType,
                        Integer expiresInSeconds, List<String> authorities) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelRefreshEnvelope(boolean success, KernelSession data, String message, String errorCode) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelUserDetail(
                        String id,
                        String email,
                        String firstName,
                        String lastName,
                        String username,
                        String phoneNumber, // clé JSON confirmée "phoneNumber", pas "phone"
                        List<String> roles,
                        List<String> permissions,
                        String businessActorId,
                        String businessActorStatus,
                        String actorId) {
        }

        /**
         * Enveloppe standard du Kernel Core ({@code {success, data, message, errorCode, timestamp}}) : sans cet
         * unwrap, tous les champs de KernelUserDetail sont null.
         */
        @JsonIgnoreProperties(ignoreUnknown = true)
        record KernelUserDetailEnvelope(boolean success, KernelUserDetail data, String message, String errorCode) {
        }

        // ─── Compatibilité : alias pratiques pour les anciens champs mappés ────────

        /** DTO de mise à jour de profil (utilisé par RemoteUserAdapter) */
        record UpdateProfileDto(String firstName, String lastName, String phone) {
        }

        /** DTO de changement de mot de passe (non supporté nativement Kernel Core) */
        record ChangePasswordDto(String currentPassword, String newPassword) {
        }
}
