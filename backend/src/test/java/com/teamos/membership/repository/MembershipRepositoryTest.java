package com.teamos.membership.repository;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class MembershipRepositoryTest {

    private final MembershipRepository membershipRepository;
    private final EntityManager entityManager;

    @Autowired
    MembershipRepositoryTest(
            MembershipRepository membershipRepository,
            EntityManager entityManager
    ) {
        this.membershipRepository = membershipRepository;
        this.entityManager = entityManager;
    }

    @Test
    void findByUserIdAndOrganizationIdReturnsMembership() {
        TestData testData = createTestData();

        Membership found = membershipRepository
                .findByUserIdAndOrganizationId(
                        testData.user().getId(),
                        testData.organization().getId()
                )
                .orElseThrow();

        assertEquals(testData.membership().getId(), found.getId());
    }

    @Test
    void findByUserIdReturnsMembership() {
        TestData testData = createTestData();

        assertEquals(
                1,
                membershipRepository.findByUserId(testData.user().getId()).size()
        );
    }

    @Test
    void findByOrganizationIdReturnsMembership() {
        TestData testData = createTestData();

        assertEquals(
                1,
                membershipRepository.findByOrganizationId(testData.organization().getId()).size()
        );
    }

    @Test
    void existsByUserIdAndOrganizationIdReturnsTrue() {
        TestData testData = createTestData();

        assertTrue(membershipRepository.existsByUserIdAndOrganizationId(
                testData.user().getId(),
                testData.organization().getId()
        ));
    }

    @Test
    void existsByUserIdAndOrganizationIdReturnsFalse() {
        assertFalse(membershipRepository.existsByUserIdAndOrganizationId(
                UUID.randomUUID(),
                UUID.randomUUID()
        ));
    }

    @Test
    void activeMembershipListingFiltersInactiveMembershipsAndOrganizations() {
        TestData testData = createTestData();
        Membership membership = entityManager.find(
                Membership.class,
                testData.membership().getId()
        );

        assertEquals(
                1,
                membershipRepository.findActiveMembershipsWithActiveOrganizationsByUserId(
                        testData.user().getId(),
                        MembershipStatus.ACTIVE,
                        OrganizationStatus.ACTIVE
                ).size()
        );

        ReflectionTestUtils.setField(
                membership,
                "status",
                MembershipStatus.SUSPENDED
        );
        entityManager.flush();
        assertTrue(membershipRepository
                .findActiveMembershipsWithActiveOrganizationsByUserId(
                        testData.user().getId(),
                        MembershipStatus.ACTIVE,
                        OrganizationStatus.ACTIVE
                )
                .isEmpty());
    }

    @Test
    void duplicateMembershipViolatesUniqueConstraint() {
        TestData testData = createTestData();

        Membership duplicate = createMembership(
                testData.user(),
                testData.organization(),
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> membershipRepository.saveAndFlush(duplicate)
        );
    }

    @Test
    void timestampsAreManagedWhenMembershipIsPersistedAndUpdated() {
        TestData testData = createTestData();

        User user = entityManager.find(User.class, testData.user().getId());
        Organization organization = entityManager.find(
                Organization.class,
                testData.organization().getId()
        );
        Membership membership = membershipRepository.findById(testData.membership().getId())
                .orElseThrow();

        assertNotNull(user.getCreatedAt());
        assertNotNull(user.getUpdatedAt());
        assertNotNull(organization.getCreatedAt());
        assertNotNull(organization.getUpdatedAt());
        assertNotNull(membership.getCreatedAt());
        assertNotNull(membership.getUpdatedAt());

        var createdAtBeforeUpdate = membership.getCreatedAt();
        var updatedAtBeforeUpdate = membership.getUpdatedAt();
        ReflectionTestUtils.setField(membership, "status", MembershipStatus.SUSPENDED);

        entityManager.flush();
        entityManager.refresh(membership);

        assertEquals(createdAtBeforeUpdate, membership.getCreatedAt());
        assertTrue(membership.getUpdatedAt().isAfter(updatedAtBeforeUpdate));
    }

    private TestData createTestData() {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(
                user,
                "email",
                "membership-" + UUID.randomUUID() + "@example.com"
        );
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");

        Organization organization = BeanUtils.instantiateClass(Organization.class);
        ReflectionTestUtils.setField(organization, "name", "Test Organization");
        ReflectionTestUtils.setField(
                organization,
                "slug",
                "test-" + UUID.randomUUID()
        );
        ReflectionTestUtils.setField(organization, "status", OrganizationStatus.ACTIVE);

        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.flush();

        Membership membership = createMembership(
                user,
                organization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        );
        entityManager.persist(membership);
        entityManager.flush();
        entityManager.clear();

        return new TestData(user, organization, membership);
    }

    private Membership createMembership(
            User user,
            Organization organization,
            MembershipRole role,
            MembershipStatus status
    ) {
        Membership membership = BeanUtils.instantiateClass(Membership.class);

        ReflectionTestUtils.setField(membership, "user", user);
        ReflectionTestUtils.setField(membership, "organization", organization);
        ReflectionTestUtils.setField(membership, "role", role);
        ReflectionTestUtils.setField(membership, "status", status);

        return membership;
    }

    private record TestData(
            User user,
            Organization organization,
            Membership membership
    ) {
    }
}
