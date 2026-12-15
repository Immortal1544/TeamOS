package com.teamos.membership.service;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class ConcurrentMembershipRoleRemovalIntegrationTest {

    private final MembershipService membershipService;
    private final MembershipRepository membershipRepository;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @Autowired
    ConcurrentMembershipRoleRemovalIntegrationTest(
            MembershipService membershipService,
            MembershipRepository membershipRepository,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this.membershipService = membershipService;
        this.membershipRepository = membershipRepository;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
    }

    @Test
    void concurrentPromotionAndAdminRemovalCannotBypassTheRolePolicy() throws Exception {
        Fixture fixture = createCommittedFixture();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<String> promotion = executor.submit(() -> runAs(
                    fixture.ownerId(), ready, start, () -> {
                        membershipService.changeMemberRole(
                                fixture.organizationId(), fixture.targetMembershipId(), MembershipRole.ADMIN);
                        return "PROMOTED";
                    }
            ));
            Future<String> removal = executor.submit(() -> runAs(
                    fixture.adminId(), ready, start, () -> {
                        membershipService.removeMember(
                                fixture.organizationId(), fixture.targetMembershipId());
                        return "REMOVED";
                    }
            ));

            assertTrue(ready.await(20, TimeUnit.SECONDS), "Both operations must reach the start barrier");
            start.countDown();
            String promotionResult = promotion.get(30, TimeUnit.SECONDS);
            String removalResult = removal.get(30, TimeUnit.SECONDS);

            TransactionTemplate verification = new TransactionTemplate(transactionManager);
            verification.executeWithoutResult(status -> {
                Optional<Membership> current = membershipRepository.findByIdAndOrganizationIdForUpdate(
                        fixture.targetMembershipId(), fixture.organizationId());
                if ("REMOVED".equals(removalResult)) {
                    assertEquals("MISSING", promotionResult);
                    assertTrue(current.isEmpty());
                } else {
                    assertEquals("PROMOTED", promotionResult);
                    assertEquals("FORBIDDEN", removalResult);
                    assertEquals(MembershipRole.ADMIN, current.orElseThrow().getRole());
                }
            });
        } finally {
            start.countDown();
            executor.shutdownNow();
            try {
                assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
            } finally {
                deleteFixture(fixture);
            }
        }
    }

    @Test
    void concurrentOwnerRemovalAndAdminAttemptAgainstOwnerCompleteWithoutLockCycle() throws Exception {
        Fixture fixture = createCommittedFixture();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<String> ownerRemoval = executor.submit(() -> runAs(
                    fixture.ownerId(), ready, start, () -> {
                        membershipService.removeMember(
                                fixture.organizationId(), fixture.adminMembershipId());
                        return "REMOVED_ADMIN";
                    }
            ));
            Future<String> adminAttempt = executor.submit(() -> runAs(
                    fixture.adminId(), ready, start, () -> {
                        membershipService.removeMember(
                                fixture.organizationId(), fixture.ownerMembershipId());
                        return "REMOVED_OWNER";
                    }
            ));

            assertTrue(ready.await(20, TimeUnit.SECONDS), "Both operations must reach the start barrier");
            start.countDown();
            assertEquals("REMOVED_ADMIN", ownerRemoval.get(30, TimeUnit.SECONDS));
            String adminResult = adminAttempt.get(30, TimeUnit.SECONDS);
            assertTrue(adminResult.equals("FORBIDDEN") || adminResult.equals("MISSING"),
                    "The admin must not remove the owner or succeed after losing membership");

            TransactionTemplate verification = new TransactionTemplate(transactionManager);
            verification.executeWithoutResult(status -> {
                assertTrue(membershipRepository.findByIdAndOrganizationIdForUpdate(
                        fixture.ownerMembershipId(), fixture.organizationId()).isPresent());
                assertTrue(membershipRepository.findByIdAndOrganizationIdForUpdate(
                        fixture.adminMembershipId(), fixture.organizationId()).isEmpty());
            });
        } finally {
            start.countDown();
            executor.shutdownNow();
            try {
                assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
            } finally {
                deleteFixture(fixture);
            }
        }
    }

    @Test
    void adminRemovalAuthorizationUsesTheRoleAfterConcurrentDemotion() throws Exception {
        Fixture fixture = createCommittedFixture();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<String> demotion = executor.submit(() -> runAs(
                    fixture.ownerId(), ready, start, () -> {
                        membershipService.changeMemberRole(
                                fixture.organizationId(), fixture.adminMembershipId(), MembershipRole.MEMBER);
                        return "DEMOTED";
                    }
            ));
            Future<String> removal = executor.submit(() -> runAs(
                    fixture.adminId(), ready, start, () -> {
                        membershipService.removeMember(
                                fixture.organizationId(), fixture.targetMembershipId());
                        return "REMOVED";
                    }
            ));

            assertTrue(ready.await(20, TimeUnit.SECONDS), "Both operations must reach the start barrier");
            start.countDown();
            String demotionResult = demotion.get(30, TimeUnit.SECONDS);
            String removalResult = removal.get(30, TimeUnit.SECONDS);
            assertEquals("DEMOTED", demotionResult);
            assertTrue(removalResult.equals("REMOVED") || removalResult.equals("FORBIDDEN"),
                    "Removal may succeed only if it is authorized before the demotion commits");

            TransactionTemplate verification = new TransactionTemplate(transactionManager);
            verification.executeWithoutResult(status -> {
                assertEquals(MembershipRole.MEMBER, membershipRepository
                        .findByIdAndOrganizationIdForUpdate(
                                fixture.adminMembershipId(), fixture.organizationId())
                        .orElseThrow().getRole());
                boolean targetMembershipExists = membershipRepository.findByIdAndOrganizationIdForUpdate(
                        fixture.targetMembershipId(), fixture.organizationId()).isPresent();
                assertEquals("REMOVED".equals(removalResult), !targetMembershipExists);
            });
        } finally {
            start.countDown();
            executor.shutdownNow();
            try {
                assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
            } finally {
                deleteFixture(fixture);
            }
        }
    }

    private String runAs(UUID userId, CountDownLatch ready, CountDownLatch start, Operation operation)
            throws InterruptedException {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "member-race@example.com", null);
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        ready.countDown();
        try {
            if (!start.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent operation start timed out");
            }
            try {
                return operation.run();
            } catch (TenantResourceNotFoundException exception) {
                return "MISSING";
            } catch (AccessDeniedException exception) {
                return "FORBIDDEN";
            } catch (MembershipConflictException exception) {
                return "FORBIDDEN";
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Fixture createCommittedFixture() {
        return new TransactionTemplate(transactionManager).execute(status -> {
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration("owner-" + suffix + "@example.com", "hash");
            User admin = User.createForRegistration("admin-" + suffix + "@example.com", "hash");
            User target = User.createForRegistration("target-" + suffix + "@example.com", "hash");
            Organization organization = Organization.createActive(
                    "Role removal race " + suffix,
                    "role-removal-race-" + suffix);
            entityManager.persist(owner);
            entityManager.persist(admin);
            entityManager.persist(target);
            entityManager.persist(organization);
            Membership ownerMembership = Membership.createOwner(owner, organization);
            Membership adminMembership = createMembership(admin, organization, MembershipRole.ADMIN);
            entityManager.persist(ownerMembership);
            entityManager.persist(adminMembership);
            Membership targetMembership = Membership.createMember(target, organization);
            entityManager.persist(targetMembership);
            entityManager.flush();
            return new Fixture(owner.getId(), admin.getId(), target.getId(),
                    organization.getId(), ownerMembership.getId(), adminMembership.getId(),
                    targetMembership.getId());
        });
    }

    private void deleteFixture(Fixture fixture) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            entityManager.createQuery("delete from Membership membership "
                            + "where membership.organization.id = :organizationId")
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from Organization organization "
                            + "where organization.id = :organizationId")
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from User user "
                            + "where user.id in (:ownerId, :adminId, :targetId)")
                    .setParameter("ownerId", fixture.ownerId())
                    .setParameter("adminId", fixture.adminId())
                    .setParameter("targetId", fixture.targetUserId())
                    .executeUpdate();
        });
    }

    private static Membership createMembership(User user, Organization organization, MembershipRole role) {
        Membership membership = Membership.createMember(user, organization);
        if (role == MembershipRole.ADMIN) membership.changeRole(MembershipRole.ADMIN);
        return membership;
    }

    @FunctionalInterface
    private interface Operation {
        String run();
    }

    private record Fixture(
            UUID ownerId,
            UUID adminId,
            UUID targetUserId,
            UUID organizationId,
            UUID ownerMembershipId,
            UUID adminMembershipId,
            UUID targetMembershipId
    ) {
    }
}
