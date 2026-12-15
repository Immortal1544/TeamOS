package com.teamos.membership.repository;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class OrganizationInvitationRepositoryTest {

    private final OrganizationInvitationRepository invitationRepository;
    private final EntityManager entityManager;

    @Autowired
    OrganizationInvitationRepositoryTest(
            OrganizationInvitationRepository invitationRepository,
            EntityManager entityManager
    ) {
        this.invitationRepository = invitationRepository;
        this.entityManager = entityManager;
    }

    @Test
    void persistsOnlyTokenHashAndSupportsScopedLookup() {
        TestData data = createTestData();
        OrganizationInvitationTokenService.GeneratedToken generatedToken =
                new OrganizationInvitationTokenService().generate();
        String hash = generatedToken.tokenHash();
        OrganizationInvitation invitation = createInvitation(data, "person@example.com", hash);
        entityManager.persist(invitation);
        entityManager.flush();
        entityManager.clear();

        OrganizationInvitation found = invitationRepository.findByTokenHash(hash).orElseThrow();

        assertEquals(hash, found.getTokenHash());
        assertFalse(found.getTokenHash().equals(generatedToken.rawToken()));
        assertTrue(invitationRepository.findByIdAndOrganization_Id(
                found.getId(),
                data.organization().getId()
        ).isPresent());
        assertTrue(invitationRepository.findByIdAndOrganization_Id(
                found.getId(),
                UUID.randomUUID()
        ).isEmpty());
    }

    @Test
    void databaseRejectsMoreThanOnePendingInvitationForOrganizationAndEmail() {
        TestData data = createTestData();
        entityManager.persist(createInvitation(data, "person@example.com", "c".repeat(64)));
        entityManager.flush();

        assertConstraintViolation(
                "uq_organization_invitations_pending_organization_email",
                () -> {
                    invitationRepository.save(createInvitation(
                            data,
                            "person@example.com",
                            "d".repeat(64)
                    ));
                    entityManager.flush();
                }
        );
    }

    @Test
    void databaseRejectsDuplicateTokenHashes() {
        TestData data = createTestData();
        entityManager.persist(createInvitation(data, "first@example.com", "a".repeat(64)));
        entityManager.persist(createInvitation(data, "second@example.com", "a".repeat(64)));

        assertConstraintViolation(
                "uq_organization_invitations_token_hash",
                entityManager::flush
        );
    }

    @Test
    void databaseRejectsInvitationRolesOtherThanMember() {
        TestData data = createTestData();
        OrganizationInvitation invitation = createInvitation(
                data,
                "person@example.com",
                "9".repeat(64)
        );
        ReflectionTestUtils.setField(invitation, "role", MembershipRole.ADMIN);
        entityManager.persist(invitation);

        assertConstraintViolation(
                "ck_organization_invitations_role",
                entityManager::flush
        );
    }

    @Test
    void completedInvitationDoesNotBlockLaterPendingInvitation() {
        TestData data = createTestData();
        OrganizationInvitation previous = createInvitation(
                data,
                "person@example.com",
                "e".repeat(64)
        );
        entityManager.persist(previous);
        entityManager.flush();
        previous.revoke(Instant.now());
        entityManager.flush();

        OrganizationInvitation replacement = createInvitation(
                data,
                "person@example.com",
                "f".repeat(64)
        );
        invitationRepository.save(replacement);
        entityManager.flush();

        assertEquals(OrganizationInvitationStatus.REVOKED, previous.getStatus());
        assertEquals(OrganizationInvitationStatus.PENDING, replacement.getStatus());
    }

    private TestData createTestData() {
        User inviter = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(inviter, "email", "inviter-" + UUID.randomUUID() + "@example.com");
        ReflectionTestUtils.setField(inviter, "passwordHash", "test-password-hash");

        Organization organization = BeanUtils.instantiateClass(Organization.class);
        ReflectionTestUtils.setField(organization, "name", "Invitation Test Organization");
        ReflectionTestUtils.setField(organization, "slug", "invitation-" + UUID.randomUUID());
        ReflectionTestUtils.setField(organization, "status", OrganizationStatus.ACTIVE);

        entityManager.persist(inviter);
        entityManager.persist(organization);
        entityManager.flush();
        return new TestData(inviter, organization);
    }

    private OrganizationInvitation createInvitation(TestData data, String email, String hash) {
        return OrganizationInvitation.create(
                data.organization(),
                data.inviter(),
                email,
                hash,
                Instant.now().plusSeconds(3_600)
        );
    }

    private void assertConstraintViolation(String expectedConstraint, Executable operation) {
        ConstraintViolationException exception = assertThrows(
                ConstraintViolationException.class,
                operation
        );
        assertEquals(expectedConstraint, exception.getConstraintName());
    }

    private record TestData(User inviter, Organization organization) {
    }
}
