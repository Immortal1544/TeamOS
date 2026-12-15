package com.teamos.membership.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.project.entity.Project;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class MembershipControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final MembershipRepository membershipRepository;
    private final PasswordEncoder passwordEncoder;
    private MockMvc mockMvc;

    @Autowired
    MembershipControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            MembershipRepository membershipRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.membershipRepository = membershipRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ownerAndAdminCanListAndAddOnlyActiveMembers() throws Exception {
        for (MembershipRole role : new MembershipRole[]{MembershipRole.OWNER, MembershipRole.ADMIN}) {
            TestData data = createTestData(role);
            String path = membersPath(data.organizationId());
            MockHttpSession session = authenticatedSession(data.managerId());

            mockMvc.perform(get(path).session(session))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].email").value(data.managerEmail()))
                    .andExpect(jsonPath("$[0].role").value(role.name()))
                    .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                    .andExpect(jsonPath("$[0].joinedAt").exists());

            User target = createUser("new-member-" + UUID.randomUUID() + "@example.com");
            entityManager.persist(target);
            entityManager.flush();

            mockMvc.perform(post(path)
                            .session(session)
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", "  " + target.getEmail().toUpperCase() + "  ",
                                    "role", "OWNER"))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.userId").value(target.getId().toString()))
                    .andExpect(jsonPath("$.email").value(target.getEmail()))
                    .andExpect(jsonPath("$.role").value("MEMBER"))
                    .andExpect(jsonPath("$.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.joinedAt").exists());

            mockMvc.perform(post(path)
                            .session(session)
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", target.getEmail()))))
                    .andExpect(status().isConflict());

            assertEquals(1, membershipRepository.findByUserIdAndOrganizationId(
                    target.getId(), data.organizationId()).stream().count());
        }
    }

    @Test
    void directMemberAdditionExpiresInvitationAndCancelsQueuedDelivery() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        User target = createUser("expired-invite-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(target);
        entityManager.flush();

        OrganizationInvitation invitation = OrganizationInvitation.create(
                entityManager.getReference(Organization.class, data.organizationId()),
                entityManager.getReference(User.class, data.managerId()),
                target.getEmail(),
                UUID.randomUUID().toString().replace("-", "")
                        + UUID.randomUUID().toString().replace("-", ""),
                Instant.now().minusSeconds(1)
        );
        entityManager.persist(invitation);
        entityManager.flush();

        UUID outboxId = UUID.randomUUID();
        InvitationEncryptionContext encryptionContext =
                new InvitationEncryptionContext(outboxId, invitation.getId());
        InvitationEncryptionProperties encryptionProperties = new InvitationEncryptionProperties();
        encryptionProperties.setActiveKeyId("membership-test-key");
        encryptionProperties.setActiveKeyBase64(
                Base64.getEncoder().encodeToString(new byte[32])
        );
        InvitationTokenEncryptionService encryptionService =
                new InvitationTokenEncryptionService(encryptionProperties);
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                encryptionContext,
                invitation,
                encryptionService.encrypt(encryptionContext, "test-invitation-token"),
                Instant.now()
        );
        entityManager.persist(outbox);
        entityManager.flush();

        mockMvc.perform(post(membersPath(data.organizationId()))
                        .session(authenticatedSession(data.managerId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", target.getEmail()))))
                .andExpect(status().isCreated());

        entityManager.clear();
        assertEquals(
                OrganizationInvitationStatus.EXPIRED,
                entityManager.find(OrganizationInvitation.class, invitation.getId()).getStatus()
        );
        InvitationEmailOutbox persistedOutbox =
                entityManager.find(InvitationEmailOutbox.class, outboxId);
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, persistedOutbox.getStatus());
        assertNull(persistedOutbox.getTokenCiphertext());
        assertNull(persistedOutbox.getEncryptionNonce());
        assertNull(persistedOutbox.getEncryptionKeyId());
        assertNull(persistedOutbox.getLeaseExpiresAt());
    }

    @Test
    void memberCannotListOrAddMembers() throws Exception {
        TestData data = createTestData(MembershipRole.MEMBER);
        User target = createUser("target-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(target);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.managerId());
        String path = membersPath(data.organizationId());

        mockMvc.perform(get(path).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(path)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", target.getEmail()))))
                .andExpect(status().isForbidden());
    }

    @Test
    void memberEndpointsRequireAuthentication() throws Exception {
        UUID organizationId = UUID.randomUUID();
        mockMvc.perform(get(membersPath(organizationId))).andExpect(status().isUnauthorized());
        mockMvc.perform(post(membersPath(organizationId))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "target@example.com"))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch(membersPath(organizationId) + "/{membershipId}/role", UUID.randomUUID())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "ADMIN"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerCanPromoteMemberAndDemoteAdmin() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership member = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);
        Membership admin = createTargetMembership(data.organizationId(), MembershipRole.ADMIN,
                MembershipStatus.ACTIVE);
        entityManager.flush();
        String path = membersPath(data.organizationId());
        MockHttpSession session = authenticatedSession(data.managerId());

        mockMvc.perform(patch(path + "/{membershipId}/role", member.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.membershipId").value(member.getId().toString()))
                .andExpect(jsonPath("$.userId").value(member.getUser().getId().toString()))
                .andExpect(jsonPath("$.email").value(member.getUser().getEmail()))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.joinedAt").isNotEmpty());

        mockMvc.perform(patch(path + "/{membershipId}/role", admin.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "MEMBER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.membershipId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.userId").value(admin.getUser().getId().toString()))
                .andExpect(jsonPath("$.email").value(admin.getUser().getEmail()))
                .andExpect(jsonPath("$.role").value("MEMBER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.joinedAt").isNotEmpty());
    }

    @Test
    void adminCannotPromoteOrDemoteMembers() throws Exception {
        assertRoleChangeForbiddenForActor(MembershipRole.ADMIN);
    }

    @Test
    void memberCannotPromoteOrDemoteMembers() throws Exception {
        assertRoleChangeForbiddenForActor(MembershipRole.MEMBER);
    }

    @Test
    void ownerCannotChangeOwnRoleOrDemoteAnOwner() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership ownMembership = membershipRepository
                .findByUserIdAndOrganizationId(data.managerId(), data.organizationId()).orElseThrow();
        Membership anotherOwner = createTargetMembership(data.organizationId(), MembershipRole.OWNER,
                MembershipStatus.ACTIVE);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.managerId());
        String path = membersPath(data.organizationId());

        mockMvc.perform(patch(path + "/{membershipId}/role", ownMembership.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "MEMBER"))))
                .andExpect(status().isConflict());
        mockMvc.perform(patch(path + "/{membershipId}/role", anotherOwner.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "MEMBER"))))
                .andExpect(status().isConflict());
        mockMvc.perform(patch(path + "/{membershipId}/role", anotherOwner.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "OWNER"))))
                .andExpect(status().isConflict());
    }

    @Test
    void suspendedMembershipCannotBeChanged() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership suspended = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.SUSPENDED);

        mockMvc.perform(patch(membersPath(data.organizationId()) + "/{membershipId}/role", suspended.getId())
                        .session(authenticatedSession(data.managerId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("role", "ADMIN"))))
                .andExpect(status().isConflict());
    }

    @Test
    void membershipFromAnotherOrganizationCannotBeChanged() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Organization otherOrganization = Organization.createActive(
                "Other Organization", "other-" + UUID.randomUUID());
        User otherUser = createUser("other-member-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(otherOrganization);
        entityManager.persist(otherUser);
        Membership otherMembership = Membership.createMember(otherUser, otherOrganization);
        entityManager.persist(otherMembership);
        entityManager.flush();

        mockMvc.perform(patch(membersPath(data.organizationId()) + "/{membershipId}/role",
                                otherMembership.getId())
                        .session(authenticatedSession(data.managerId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("role", "ADMIN"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidRoleTransitionsAreRejected() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership member = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);
        Membership admin = createTargetMembership(data.organizationId(), MembershipRole.ADMIN,
                MembershipStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.managerId());
        String path = membersPath(data.organizationId());

        for (Map.Entry<UUID, String> invalidTransition : Map.of(
                member.getId(), "MEMBER",
                admin.getId(), "ADMIN"
        ).entrySet()) {
            mockMvc.perform(patch(path + "/{membershipId}/role", invalidTransition.getKey())
                            .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("role", invalidTransition.getValue()))))
                    .andExpect(status().isConflict());
        }
        mockMvc.perform(patch(path + "/{membershipId}/role", member.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "OWNER"))))
                .andExpect(status().isConflict());
    }

    @Test
    void ownerCanRemoveMemberAndAdmin() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership member = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);
        Membership admin = createTargetMembership(data.organizationId(), MembershipRole.ADMIN,
                MembershipStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.managerId());

        mockMvc.perform(delete(memberPath(data.organizationId(), member.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(memberPath(data.organizationId(), admin.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isNoContent());

        assertEquals(false, membershipRepository.existsByUserIdAndOrganizationId(
                member.getUser().getId(), data.organizationId()));
        assertEquals(false, membershipRepository.existsByUserIdAndOrganizationId(
                admin.getUser().getId(), data.organizationId()));
    }

    @Test
    void adminCanRemoveMemberButCannotRemoveAdmin() throws Exception {
        TestData data = createTestData(MembershipRole.ADMIN);
        Membership member = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);
        Membership admin = createTargetMembership(data.organizationId(), MembershipRole.ADMIN,
                MembershipStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.managerId());
        String path = membersPath(data.organizationId());

        mockMvc.perform(delete(memberPath(data.organizationId(), member.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(memberPath(data.organizationId(), admin.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void memberCannotRemoveAnyone() throws Exception {
        TestData data = createTestData(MembershipRole.MEMBER);
        Membership target = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);

        mockMvc.perform(delete(memberPath(data.organizationId(), target.getId()))
                        .session(authenticatedSession(data.managerId())).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void selfRemovalAndOwnerRemovalAreConflicts() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership ownMembership = membershipRepository
                .findByUserIdAndOrganizationId(data.managerId(), data.organizationId()).orElseThrow();
        Membership anotherOwner = createTargetMembership(data.organizationId(), MembershipRole.OWNER,
                MembershipStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.managerId());

        mockMvc.perform(delete(memberPath(data.organizationId(), ownMembership.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isConflict());
        mockMvc.perform(delete(memberPath(data.organizationId(), anotherOwner.getId()))
                        .session(session).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void suspendedMembershipCannotBeRemoved() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Membership suspended = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.SUSPENDED);

        mockMvc.perform(delete(memberPath(data.organizationId(), suspended.getId()))
                        .session(authenticatedSession(data.managerId())).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void crossOrganizationMembershipCannotBeRemoved() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Organization otherOrganization = Organization.createActive(
                "Other Organization", "other-" + UUID.randomUUID());
        User otherUser = createUser("foreign-member-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(otherOrganization);
        entityManager.persist(otherUser);
        Membership foreignMembership = Membership.createMember(otherUser, otherOrganization);
        entityManager.persist(foreignMembership);
        entityManager.flush();

        mockMvc.perform(delete(memberPath(data.organizationId(), foreignMembership.getId()))
                        .session(authenticatedSession(data.managerId())).with(csrf()))
                .andExpect(status().isNotFound());
        assertEquals(true, membershipRepository.existsByUserIdAndOrganizationId(
                otherUser.getId(), otherOrganization.getId()));
    }

    @Test
    void unauthenticatedRemovalIsRejected() throws Exception {
        mockMvc.perform(delete(memberPath(UUID.randomUUID(), UUID.randomUUID())).with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void duplicateRemovalIsSafeAndRemovalPreservesUserOtherOrganizationAndHistory() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        String suffix = UUID.randomUUID().toString();
        String email = "removal-user-" + suffix + "@example.com";
        String password = "valid-test-password-123";
        User targetUser = User.createForRegistration(email, passwordEncoder.encode(password));
        Organization otherOrganization = Organization.createActive(
                "Other organization " + suffix,
                "other-removal-" + suffix);
        entityManager.persist(targetUser);
        entityManager.persist(otherOrganization);
        Membership targetMembership = Membership.createMember(
                targetUser,
                entityManager.getReference(Organization.class, data.organizationId())
        );
        entityManager.persist(targetMembership);
        entityManager.persist(Membership.createMember(targetUser, otherOrganization));

        Workspace workspace = Workspace.create(
                entityManager.getReference(Organization.class, data.organizationId()),
                "Preserved workspace");
        entityManager.persist(workspace);
        entityManager.flush();
        Project project = Project.create(workspace, "Preserved project", null);
        entityManager.persist(project);
        entityManager.flush();
        Task task = Task.create(project, "Preserved task", null, TaskPriority.MEDIUM,
                null, 0, targetUser);
        entityManager.persist(task);
        entityManager.flush();
        ActivityEvent activity = ActivityEvent.create(
                entityManager.getReference(Organization.class, data.organizationId()),
                targetUser,
                ActivityEventType.TASK_CREATED,
                ActivityResourceType.TASK,
                task.getId(),
                null
        );
        Notification notification = Notification.create(
                targetUser,
                entityManager.getReference(Organization.class, data.organizationId()),
                task,
                NotificationType.TASK_ASSIGNED
        );
        entityManager.persist(activity);
        entityManager.persist(notification);
        entityManager.flush();

        String removePath = memberPath(data.organizationId(), targetMembership.getId());
        mockMvc.perform(delete(removePath).session(authenticatedSession(data.managerId())).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(removePath).session(authenticatedSession(data.managerId())).with(csrf()))
                .andExpect(status().isNotFound());

        assertEquals(targetUser.getId(), entityManager.find(User.class, targetUser.getId()).getId());
        assertEquals(true, membershipRepository.existsByUserIdAndOrganizationId(
                targetUser.getId(), otherOrganization.getId()));
        assertEquals(1L, entityManager.createQuery(
                "select count(task) from Task task where task.id = :id", Long.class)
                .setParameter("id", task.getId()).getSingleResult());
        assertEquals(targetUser.getId(), entityManager.find(Task.class, task.getId()).getAssignee().getId());
        assertEquals(1L, entityManager.createQuery(
                "select count(event) from ActivityEvent event where event.id = :id", Long.class)
                .setParameter("id", activity.getId()).getSingleResult());
        assertEquals(1L, entityManager.createQuery(
                "select count(notification) from Notification notification where notification.id = :id",
                Long.class).setParameter("id", notification.getId()).getSingleResult());

        mockMvc.perform(get("/api/v1/organizations/{organizationId}/workspaces", data.organizationId())
                        .session(authenticatedSession(targetUser.getId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/workspaces", otherOrganization.getId())
                        .session(authenticatedSession(targetUser.getId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/auth/me").session(authenticatedSession(targetUser.getId())))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password))))
                .andExpect(status().isOk());
    }

    private void assertRoleChangeForbiddenForActor(MembershipRole actorRole) throws Exception {
        TestData data = createTestData(actorRole);
        Membership member = createTargetMembership(data.organizationId(), MembershipRole.MEMBER,
                MembershipStatus.ACTIVE);
        Membership admin = createTargetMembership(data.organizationId(), MembershipRole.ADMIN,
                MembershipStatus.ACTIVE);
        String path = membersPath(data.organizationId());
        MockHttpSession session = authenticatedSession(data.managerId());

        mockMvc.perform(patch(path + "/{membershipId}/role", member.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "ADMIN"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(path + "/{membershipId}/role", admin.getId())
                        .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "MEMBER"))))
                .andExpect(status().isForbidden());
    }

    private Membership createTargetMembership(
            UUID organizationId,
            MembershipRole role,
            MembershipStatus status
    ) {
        User user = createUser("target-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(user);
        Membership membership = createMembership(
                user,
                entityManager.getReference(Organization.class, organizationId),
                role
        );
        ReflectionTestUtils.setField(membership, "status", status);
        entityManager.persist(membership);
        entityManager.flush();
        return membership;
    }

    @Test
    void unknownTargetEmailReturnsSafeNotFound() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        mockMvc.perform(post(membersPath(data.organizationId()))
                        .session(authenticatedSession(data.managerId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "unknown-" + UUID.randomUUID() + "@example.com"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));
    }

    @Test
    void duplicateMemberIsRejectedAndExistingOwnerRoleIsUnchanged() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        User existingOwner = createUser("second-owner-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(existingOwner);
        entityManager.persist(Membership.createOwner(
                existingOwner,
                entityManager.getReference(Organization.class, data.organizationId())
        ));
        entityManager.flush();
        String path = membersPath(data.organizationId());

        mockMvc.perform(post(path)
                        .session(authenticatedSession(data.managerId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", existingOwner.getEmail()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("User is already a member of this organization"));

        entityManager.clear();
        assertEquals(MembershipRole.OWNER, membershipRepository
                .findByUserIdAndOrganizationId(existingOwner.getId(), data.organizationId())
                .orElseThrow().getRole());
    }

    @Test
    void callerWithoutMembershipCannotAccessAnotherOrganizationMembers() throws Exception {
        TestData data = createTestData(MembershipRole.OWNER);
        Organization otherOrganization = Organization.createActive(
                "Other Organization",
                "other-" + UUID.randomUUID()
        );
        entityManager.persist(otherOrganization);
        User target = createUser("cross-tenant-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(target);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.managerId());
        String otherPath = membersPath(otherOrganization.getId());

        mockMvc.perform(get(otherPath).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(otherPath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", target.getEmail()))))
                .andExpect(status().isForbidden());
    }

    private TestData createTestData(MembershipRole role) {
        String suffix = UUID.randomUUID().toString();
        String email = "manager-" + suffix + "@example.com";
        User manager = createUser(email);
        Organization organization = Organization.createActive(
                "Organization " + suffix,
                "organization-" + suffix
        );
        entityManager.persist(manager);
        entityManager.persist(organization);
        entityManager.persist(role == MembershipRole.OWNER
                ? Membership.createOwner(manager, organization)
                : createMembership(manager, organization, role));
        entityManager.flush();
        return new TestData(manager.getId(), organization.getId(), email);
    }

    private Membership createMembership(User user, Organization organization, MembershipRole role) {
        Membership membership = BeanUtils.instantiateClass(Membership.class);
        ReflectionTestUtils.setField(membership, "user", user);
        ReflectionTestUtils.setField(membership, "organization", organization);
        ReflectionTestUtils.setField(membership, "role", role);
        ReflectionTestUtils.setField(membership, "status", MembershipStatus.ACTIVE);
        return membership;
    }

    private User createUser(String email) {
        return User.createForRegistration(email, "test-password-hash");
    }

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    private String membersPath(UUID organizationId) {
        return "/api/v1/organizations/" + organizationId + "/members";
    }

    private String memberPath(UUID organizationId, UUID membershipId) {
        return membersPath(organizationId) + "/" + membershipId;
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private record TestData(UUID managerId, UUID organizationId, String managerEmail) {
    }
}
