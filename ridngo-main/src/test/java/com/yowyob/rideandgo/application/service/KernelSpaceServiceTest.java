package com.yowyob.rideandgo.application.service;

import com.yowyob.rideandgo.domain.exception.KernelApprovalPendingException;
import com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException;
import com.yowyob.rideandgo.domain.model.KernelOrganizationRequest;
import com.yowyob.rideandgo.domain.model.KernelSpace;
import com.yowyob.rideandgo.domain.model.KernelSpaceCodes;
import com.yowyob.rideandgo.domain.model.User;
import com.yowyob.rideandgo.domain.model.enums.KernelSpaceStatus;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort.AgencyRef;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort.BusinessActorRef;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort.OrganizationRef;
import com.yowyob.rideandgo.domain.ports.out.KernelSpaceRepositoryPort;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KernelSpaceServiceTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID agencyId = UUID.randomUUID();

    private final KernelOrganizationPort kernel = mock(KernelOrganizationPort.class);
    private final UserRepositoryPort users = mock(UserRepositoryPort.class);
    private final InMemorySpaces spaces = new InMemorySpaces();
    private KernelSpaceService service;

    @BeforeEach
    void setUp() {
        service = new KernelSpaceService(spaces, kernel, users, List.of("RESOURCE", "NOTIFICATION"),
                "ORGANIZATION_ADMIN");
        when(users.findUserById(userId)).thenReturn(Mono.just(User.builder().id(userId).name("peggy")
                .firstName("Peggy").lastName("N.").email("peggy@example.com").telephone("690000000").build()));
        when(kernel.ensureOwnerRole(any(), any(), any())).thenReturn(Mono.empty());
        when(kernel.ensureServices(any(), anyList())).thenReturn(Mono.empty());
        when(kernel.findMyOrganizations()).thenReturn(Flux.empty());
        when(kernel.attachDocument(any(), any(), any())).thenReturn(Mono.empty());
    }

    private final KernelOrganizationRequest.Document identity =
            new KernelOrganizationRequest.Document("file-1", "IDENTIFICATION", "CNI");

    /** Formulaire d'organisation déjà rempli par le chauffeur dans RidnGo. */
    private void requested() {
        spaces.save(KernelSpace.builder().userId(userId).status(KernelSpaceStatus.PENDING_APPROVAL)
                .organizationRequest(new KernelOrganizationRequest("Taxi Peggy", "Taxi Peggy SARL", null, null, null,
                        null, null, null, null, null, null, true, List.of(identity)))
                .build()).block();
    }

    @Test
    void driverWithoutOrganizationIsAskedToCreateIt() {
        when(kernel.findMyBusinessActor()).thenReturn(Mono.empty());
        when(kernel.createBusinessActor(any())).thenReturn(Mono.just(new BusinessActorRef(actorId, "PENDING_REVIEW")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.NEEDS_ORGANIZATION, space.status());
                    assertEquals(actorId, space.businessActorId());
                    assertTrue(space.explain().contains("Créez votre organisation"));
                })
                .verifyComplete();
        verify(kernel, never()).createOrganization(any(), any(), any());
    }

    @Test
    void submittedOrganizationUploadsDocumentsOnTheBusinessActorAndWaitsForItsApproval() {
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, "PENDING_REVIEW")));
        when(kernel.uploadDocument(any(), eq("cni.pdf"), eq("IDENTIFICATION"))).thenReturn(Mono.just("file-9"));
        var form = new KernelOrganizationRequest("Taxi Peggy", "Taxi Peggy SARL", null, null, null, null, null, null,
                null, null, null, true, List.of());

        StepVerifier.create(service.submitOrganization(userId, form, List.of(
                        new KernelSpaceService.DocumentUpload("IDENTIFICATION", "CNI", "cni.pdf", new byte[] {1}))))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.PENDING_APPROVAL, space.status());
                    assertEquals("file-9", space.organizationRequest().documents().get(0).fileId());
                    assertTrue(space.statusMessage().contains("Taxi Peggy"));
                })
                .verifyComplete();
        verify(kernel).attachDocument(eq("BUSINESS_ACTOR"), eq(actorId), any());
        verify(kernel, never()).createOrganization(any(), any(), any());
    }

    @Test
    void organizationFormNeedsAnIdentityDocument() {
        var form = new KernelOrganizationRequest("Taxi Peggy", "Taxi Peggy SARL", null, null, null, null, null, null,
                null, null, null, true, List.of());
        StepVerifier.create(service.submitOrganization(userId, form, List.of()))
                .expectError(IllegalArgumentException.class)
                .verify();
        verify(kernel, never()).createBusinessActor(any());
    }

    @Test
    void approvedDriverGetsTheRequestedOrganizationWithItsDocumentsAndAgency() {
        requested();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.empty());
        when(kernel.createBusinessActor(any())).thenReturn(Mono.just(new BusinessActorRef(actorId, "APPROVED")));
        when(kernel.findMyOrganizations()).thenReturn(Flux.empty());
        when(kernel.createOrganization(eq(actorId), eq(userId), any()))
                .thenReturn(Mono.just(new OrganizationRef(orgId, "X", true, "APPROVED")));
        when(kernel.findAgencies(orgId)).thenReturn(Flux.empty());
        when(kernel.createAgency(eq(orgId), any())).thenReturn(Mono.just(new AgencyRef(agencyId, null)));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.READY, space.status());
                    assertEquals(actorId, space.businessActorId());
                    assertEquals(orgId, space.organizationId());
                    assertEquals(agencyId, space.agencyId());
                    assertTrue(space.isReady());
                })
                .verifyComplete();

        verify(kernel).ensureOwnerRole(userId, orgId, "ORGANIZATION_ADMIN");
        verify(kernel).ensureServices(orgId, List.of("RESOURCE", "NOTIFICATION"));
        verify(kernel).attachDocument("ORGANIZATION", orgId, identity);
        assertTrue(spaces.get(userId).isReady());
    }

    @Test
    void businessActorAwaitingValidationStopsBeforeOrganization() {
        requested();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.empty());
        when(kernel.createBusinessActor(any()))
                .thenReturn(Mono.just(new BusinessActorRef(actorId, "PENDING_REVIEW")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.PENDING_APPROVAL, space.status());
                    assertEquals(actorId, space.businessActorId());
                    assertTrue(space.statusMessage().contains("validation"));
                })
                .verifyComplete();

        verify(kernel, never()).createOrganization(any(), any(), any());
    }

    @Test
    void kernelRefusingOrganizationUntilApprovalKeepsProgress() {
        requested();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, null)));
        when(kernel.findMyOrganizations()).thenReturn(Flux.empty());
        when(kernel.createOrganization(eq(actorId), eq(userId), any()))
                .thenReturn(Mono.error(new KernelApprovalPendingException("Profil business à valider.")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.PENDING_APPROVAL, space.status());
                    assertEquals(actorId, space.businessActorId());
                    assertEquals("Profil business à valider.", space.statusMessage());
                })
                .verifyComplete();
    }

    @Test
    void resumingFindsExistingOrganizationAndAgencyWithoutDuplicates() {
        spaces.save(KernelSpace.builder().userId(userId).businessActorId(actorId).organizationId(orgId)
                .status(KernelSpaceStatus.PENDING_APPROVAL).build()).block();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, "APPROVED")));
        when(kernel.findMyOrganizations()).thenReturn(Flux.just(
                new OrganizationRef(UUID.randomUUID(), "AUTRE-ORG", false, "APPROVED"),
                new OrganizationRef(orgId, KernelSpaceCodes.organizationCode(userId), true, "APPROVED")));
        when(kernel.findAgencies(orgId)).thenReturn(Flux.just(new AgencyRef(agencyId, "APPROVED")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.READY, space.status());
                    assertEquals(orgId, space.organizationId());
                    assertEquals(agencyId, space.agencyId());
                })
                .verifyComplete();

        verify(kernel, never()).createBusinessActor(any());
        verify(kernel, never()).createOrganization(any(), any(), any());
        verify(kernel, never()).createAgency(any(), any());
    }

    @Test
    void otherOrganizationsOfTheUserAreNotReused() {
        requested();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, "APPROVED")));
        when(kernel.findMyOrganizations())
                .thenReturn(Flux.just(new OrganizationRef(UUID.randomUUID(), "SA-ENTREPRISE", false, "APPROVED")));
        when(kernel.createOrganization(eq(actorId), eq(userId), any()))
                .thenReturn(Mono.just(new OrganizationRef(orgId, null, true, "APPROVED")));
        when(kernel.findAgencies(orgId)).thenReturn(Flux.empty());
        when(kernel.createAgency(eq(orgId), any())).thenReturn(Mono.just(new AgencyRef(agencyId, null)));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> assertEquals(orgId, space.organizationId()))
                .verifyComplete();
    }

    @Test
    void ownerRoleAndServicesFailuresDoNotBlockTheSpace() {
        requested();
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, "APPROVED")));
        when(kernel.findMyOrganizations()).thenReturn(Flux.empty());
        when(kernel.createOrganization(eq(actorId), eq(userId), any()))
                .thenReturn(Mono.just(new OrganizationRef(orgId, null, true, null)));
        when(kernel.findAgencies(orgId)).thenReturn(Flux.empty());
        when(kernel.createAgency(eq(orgId), any())).thenReturn(Mono.just(new AgencyRef(agencyId, null)));
        when(kernel.ensureOwnerRole(any(), any(), any())).thenReturn(Mono.error(new IllegalStateException("403")));
        when(kernel.ensureServices(any(), anyList())).thenReturn(Mono.error(new IllegalStateException("quota")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> assertEquals(KernelSpaceStatus.READY, space.status()))
                .verifyComplete();
    }

    @Test
    void unexpectedKernelErrorIsRecordedNotThrown() {
        when(kernel.findMyBusinessActor()).thenReturn(Mono.error(new IllegalStateException("Kernel indisponible")));

        StepVerifier.create(service.ensureSpace(userId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.ERROR, space.status());
                    assertEquals("Kernel indisponible", space.statusMessage());
                })
                .verifyComplete();
    }

    @Test
    void readySpaceMakesNoKernelCall() {
        spaces.save(KernelSpace.builder().userId(userId).businessActorId(actorId).organizationId(orgId)
                .agencyId(agencyId).status(KernelSpaceStatus.READY).build()).block();

        StepVerifier.create(service.requireReadySpace(userId))
                .assertNext(space -> assertEquals(orgId, space.organizationId()))
                .verifyComplete();

        verify(kernel, never()).findMyBusinessActor();
    }

    @Test
    void requireReadySpaceAsksForTheOrganization() {
        when(kernel.findMyBusinessActor()).thenReturn(Mono.just(new BusinessActorRef(actorId, "PENDING")));

        StepVerifier.create(service.requireReadySpace(userId))
                .expectErrorSatisfies(e -> {
                    assertTrue(e instanceof KernelSpaceNotReadyException);
                    assertTrue(e.getMessage().contains("Créez votre organisation"));
                })
                .verify();
    }

    @Test
    void kernelDefaultOrganizationAndAgencyAreAdopted() {
        UUID headquarter = UUID.randomUUID();
        when(kernel.findAgencies(orgId)).thenReturn(Flux.just(
                new AgencyRef(headquarter, "APPROVED", true, true),
                new AgencyRef(agencyId, "APPROVED", false, true)));

        StepVerifier.create(service.ensureSpace(userId, orgId, agencyId))
                .assertNext(space -> {
                    assertEquals(KernelSpaceStatus.READY, space.status());
                    assertEquals(orgId, space.organizationId());
                    assertEquals(agencyId, space.agencyId()); // celle du jeton, même si ce n'est pas le siège
                })
                .verifyComplete();

        verify(kernel, never()).findMyBusinessActor();
        verify(kernel, never()).createBusinessActor(any());
        verify(kernel, never()).createOrganization(any(), any(), any());
        verify(kernel, never()).createAgency(any(), any());
    }

    @Test
    void kernelDefaultOrganizationWithoutAgencyInTokenUsesItsHeadquarter() {
        UUID branch = UUID.randomUUID();
        when(kernel.findAgencies(orgId)).thenReturn(Flux.just(
                new AgencyRef(branch, "APPROVED", false, true),
                new AgencyRef(agencyId, "APPROVED", true, true)));

        StepVerifier.create(service.ensureSpace(userId, orgId, null))
                .assertNext(space -> assertEquals(agencyId, space.agencyId()))
                .verifyComplete();
        verify(kernel, never()).createAgency(any(), any());
    }

    @Test
    void kernelDefaultOrganizationWithoutAnyAgencyGetsOne() {
        when(kernel.findAgencies(orgId)).thenReturn(Flux.empty());
        when(kernel.createAgency(eq(orgId), any())).thenReturn(Mono.just(new AgencyRef(agencyId, null)));

        StepVerifier.create(service.ensureSpace(userId, orgId, null))
                .assertNext(space -> {
                    assertTrue(space.isReady());
                    assertEquals(agencyId, space.agencyId());
                })
                .verifyComplete();
        verify(kernel, never()).createOrganization(any(), any(), any());
    }

    @Test
    void retainedOrganizationIsKeptWhenTheTokenCarriesAnother() {
        spaces.save(KernelSpace.builder().userId(userId).organizationId(orgId)
                .status(KernelSpaceStatus.ERROR).build()).block();
        UUID otherOrg = UUID.randomUUID();
        when(kernel.findAgencies(orgId)).thenReturn(Flux.just(new AgencyRef(agencyId, "APPROVED")));

        StepVerifier.create(service.ensureSpace(userId, otherOrg, UUID.randomUUID()))
                .assertNext(space -> {
                    assertEquals(orgId, space.organizationId());
                    assertEquals(agencyId, space.agencyId());
                })
                .verifyComplete();
        verify(kernel, never()).findAgencies(otherOrg);
    }

    /** Dépôt en mémoire : garde l'état entre les étapes comme la table kernel_spaces. */
    private static final class InMemorySpaces implements KernelSpaceRepositoryPort {
        private final Map<UUID, KernelSpace> rows = new ConcurrentHashMap<>();

        @Override
        public Mono<KernelSpace> findByUserId(UUID userId) {
            return Mono.justOrEmpty(rows.get(userId));
        }

        @Override
        public Mono<KernelSpace> save(KernelSpace space) {
            rows.put(space.userId(), space);
            return Mono.just(space);
        }

        KernelSpace get(UUID userId) {
            return rows.get(userId);
        }
    }
}
