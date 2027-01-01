package com.teamos.membership.service;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.support.PostgreSqlAdvisoryLockTestSupport;
import com.teamos.organization.entity.Organization;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Timeout;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class ConcurrentMembershipAdditionIntegrationTest {

    private final MembershipService membershipService;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final JdbcTemplate jdbcTemplate;
    private final DataSource dataSource;

    @MockitoSpyBean
    private OrganizationEmailLockService organizationEmailLockService;

    @Autowired
    ConcurrentMembershipAdditionIntegrationTest(
            MembershipService membershipService,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            JdbcTemplate jdbcTemplate,
            DataSource dataSource
    ) {
        this.membershipService = membershipService;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
        this.jdbcTemplate = jdbcTemplate;
        this.dataSource = dataSource;
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void concurrentAttemptsCreateOnlyOneMembership() throws Exception {
        Fixture fixture = createCommittedFixture();
        CountDownLatch firstLockAcquired = new CountDownLatch(1);
        CountDownLatch secondBackendCaptured = new CountDownLatch(1);
        CountDownLatch allowFirstToProceed = new CountDownLatch(1);
        AtomicInteger lockCalls = new AtomicInteger();
        AtomicInteger holderBackendPid = new AtomicInteger();
        AtomicInteger waiterBackendPid = new AtomicInteger();
        PostgreSqlAdvisoryLockTestSupport.Race race = new PostgreSqlAdvisoryLockTestSupport.Race(
                firstLockAcquired, secondBackendCaptured, allowFirstToProceed);
        Throwable primaryFailure = null;
        try (race) {
            doAnswer(invocation -> {
                int call = lockCalls.incrementAndGet();
                if (call == 1) {
                    invocation.callRealMethod();
                    holderBackendPid.set(PostgreSqlAdvisoryLockTestSupport
                            .currentTransactionBackendPid(jdbcTemplate, dataSource));
                    firstLockAcquired.countDown();
                    allowFirstToProceed.await();
                    return null;
                }
                // Arrival order is not lock order: request the lock only after the holder has it.
                if (!firstLockAcquired.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Holder did not acquire the advisory lock");
                }
                int backendPid = PostgreSqlAdvisoryLockTestSupport
                        .currentTransactionBackendPid(jdbcTemplate, dataSource);
                waiterBackendPid.set(backendPid);
                secondBackendCaptured.countDown();
                invocation.callRealMethod();
                int backendPidAfterLock = PostgreSqlAdvisoryLockTestSupport
                        .currentTransactionBackendPid(jdbcTemplate, dataSource);
                if (backendPid != backendPidAfterLock) {
                    throw new IllegalStateException("Waiter backend PID changed during transaction");
                }
                return null;
            }).when(organizationEmailLockService).acquire(
                    fixture.organizationId(),
                    fixture.targetEmail()
            );

            Future<Boolean> first = race.submit(() -> addMember(fixture, fixture.ownerId()));
            Future<Boolean> second = race.submit(() -> addMember(fixture, fixture.adminId()));
            race.await(firstLockAcquired, 15, TimeUnit.SECONDS, "first transaction to acquire the lock");
            race.await(secondBackendCaptured, 15, TimeUnit.SECONDS, "waiter transaction backend PID");
            PostgreSqlAdvisoryLockTestSupport.awaitSameAdvisoryLockWait(
                    jdbcTemplate,
                    holderBackendPid.get(),
                    waiterBackendPid.get(),
                    java.time.Duration.ofSeconds(15)
            );
            allowFirstToProceed.countDown();
            boolean firstCreated = first.get(30, TimeUnit.SECONDS);
            boolean secondCreated = second.get(30, TimeUnit.SECONDS);

            assertTrue(firstCreated ^ secondCreated);
            TransactionTemplate verification = new TransactionTemplate(transactionManager);
            verification.executeWithoutResult(status -> {
                Long count = entityManager.createQuery("""
                                select count(membership)
                                from Membership membership
                                where membership.user.id = :userId
                                  and membership.organization.id = :organizationId
                                """, Long.class)
                        .setParameter("userId", fixture.targetUserId())
                        .setParameter("organizationId", fixture.organizationId())
                        .getSingleResult();
                assertEquals(1L, count);
                Membership membership = entityManager.createQuery("""
                                select membership
                                from Membership membership
                                where membership.user.id = :userId
                                  and membership.organization.id = :organizationId
                                """, Membership.class)
                        .setParameter("userId", fixture.targetUserId())
                        .setParameter("organizationId", fixture.organizationId())
                        .getSingleResult();
                assertEquals(MembershipRole.MEMBER, membership.getRole());
            });
        } catch (Exception | Error failure) {
            primaryFailure = failure;
            throw failure;
        } finally {
            if (!race.workersTerminated()) {
                IllegalStateException cleanupFailure = new IllegalStateException(
                        "Fixture retained because concurrency test workers did not terminate");
                if (primaryFailure != null) {
                    primaryFailure.addSuppressed(cleanupFailure);
                } else {
                    throw cleanupFailure;
                }
            } else {
                try {
                    deleteFixture(fixture);
                } catch (RuntimeException | Error cleanupFailure) {
                    if (primaryFailure != null) {
                        primaryFailure.addSuppressed(cleanupFailure);
                    } else {
                        throw cleanupFailure;
                    }
                }
            }
        }
    }

    private boolean addMember(Fixture fixture, UUID actorId) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        TeamOsPrincipal principal = new TeamOsPrincipal(
                actorId,
                "owner@example.com",
                null
        );
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
        try {
            membershipService.addMember(fixture.organizationId(), fixture.targetEmail());
            return true;
        } catch (MembershipConflictException exception) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Fixture createCommittedFixture() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        return transaction.execute(status -> {
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration("owner-" + suffix + "@example.com", "hash");
            User admin = User.createForRegistration("admin-" + suffix + "@example.com", "hash");
            User target = User.createForRegistration("target-" + suffix + "@example.com", "hash");
            Organization organization = Organization.createActive(
                    "Concurrent organization",
                    "concurrent-" + suffix
            );
            entityManager.persist(owner);
            entityManager.persist(admin);
            entityManager.persist(target);
            entityManager.persist(organization);
            entityManager.persist(Membership.createOwner(owner, organization));
            entityManager.persist(createAdminMembership(admin, organization));
            entityManager.flush();
            return new Fixture(owner.getId(), admin.getId(), target.getId(), target.getEmail(),
                    organization.getId());
        });
    }

    private void deleteFixture(Fixture fixture) {
        TransactionTemplate cleanup = new TransactionTemplate(transactionManager);
        cleanup.executeWithoutResult(status -> {
            entityManager.createQuery("delete from Membership membership where membership.organization.id = :id")
                    .setParameter("id", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from Organization organization where organization.id = :id")
                    .setParameter("id", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from User u where u.id in (:ownerId, :adminId, :targetId)")
                    .setParameter("ownerId", fixture.ownerId())
                    .setParameter("adminId", fixture.adminId())
                    .setParameter("targetId", fixture.targetUserId())
                    .executeUpdate();
        });
    }

    private Membership createAdminMembership(User admin, Organization organization) {
        Membership membership = Membership.createMember(admin, organization);
        org.springframework.test.util.ReflectionTestUtils.setField(membership, "role", MembershipRole.ADMIN);
        return membership;
    }

    private record Fixture(
            UUID ownerId,
            UUID adminId,
            UUID targetUserId,
            String targetEmail,
            UUID organizationId
    ) {
    }
}
