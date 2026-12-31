package com.teamos.task.service;

import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.repository.ActivityEventRepository;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.repository.NotificationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.project.entity.Project;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class TaskAssignmentConcurrencyIntegrationTest {

    private final TaskService taskService;
    private final TaskRepository taskRepository;
    private final ActivityEventRepository activityEventRepository;
    private final NotificationRepository notificationRepository;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @Autowired
    TaskAssignmentConcurrencyIntegrationTest(
            TaskService taskService,
            TaskRepository taskRepository,
            ActivityEventRepository activityEventRepository,
            NotificationRepository notificationRepository,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this.taskService = taskService;
        this.taskRepository = taskRepository;
        this.activityEventRepository = activityEventRepository;
        this.notificationRepository = notificationRepository;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
    }

    @Test
    void competingAssignmentsCommitOnlyTheWinnerAndItsSideEffects() throws Exception {
        Fixture fixture = createCommittedFixtures();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch bothTransactionsStaged = new CountDownLatch(2);
        CountDownLatch allowFirstCommit = new CountDownLatch(1);
        CountDownLatch allowSecondCommit = new CountDownLatch(1);

        try {
            Future<Throwable> firstTransaction = executor.submit(() ->
                    updateInTransaction(
                            fixture,
                            fixture.firstAssigneeId(),
                            bothTransactionsStaged,
                            allowFirstCommit
                    )
            );
            Future<Throwable> secondTransaction = executor.submit(() ->
                    updateInTransaction(
                            fixture,
                            fixture.secondAssigneeId(),
                            bothTransactionsStaged,
                            allowSecondCommit
                    )
            );

            assertTrue(bothTransactionsStaged.await(30, TimeUnit.SECONDS));

            allowFirstCommit.countDown();
            assertNull(firstTransaction.get(30, TimeUnit.SECONDS));

            allowSecondCommit.countDown();
            Throwable secondFailure = secondTransaction.get(30, TimeUnit.SECONDS);
            assertNotNull(secondFailure);
            assertTrue(containsOptimisticLockFailure(secondFailure));

            verifyCommittedAssignment(fixture);
        } finally {
            allowFirstCommit.countDown();
            allowSecondCommit.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
            deleteFixtures(fixture);
            SecurityContextHolder.clearContext();
        }
    }

    private Throwable updateInTransaction(
            Fixture fixture,
            UUID assigneeId,
            CountDownLatch stagedTransactions,
            CountDownLatch allowCommit
    ) {
        setAuthenticatedUser(fixture);
        try {
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            transaction.execute(status -> {
                entityManager.setFlushMode(FlushModeType.COMMIT);
                taskService.update(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        fixture.taskId(),
                        new TaskUpdateCommand(
                                0L,
                                false, null,
                                false, null,
                                false, null,
                                false, null,
                                false, null,
                                false, null,
                                true, assigneeId
                        )
                );
                stagedTransactions.countDown();
                await(allowCommit);
                return null;
            });
            return null;
        } catch (RuntimeException exception) {
            return exception;
        } finally {
            stagedTransactions.countDown();
            SecurityContextHolder.clearContext();
        }
    }

    private void verifyCommittedAssignment(Fixture fixture) {
        TransactionTemplate verification = new TransactionTemplate(transactionManager);
        verification.executeWithoutResult(status -> {
            entityManager.clear();

            Task persistedTask = taskRepository.findById(fixture.taskId()).orElseThrow();
            assertEquals(fixture.firstAssigneeId(), persistedTask.getAssignee().getId());

            Page<ActivityEvent> events = activityEventRepository
                    .findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
                            fixture.organizationId(),
                            PageRequest.of(0, 100)
                    );
            long assignmentEvents = events.getContent().stream()
                    .filter(event -> fixture.taskId().equals(event.getResourceId()))
                    .filter(event -> event.getEventType() == ActivityEventType.TASK_ASSIGNED)
                    .count();
            assertEquals(1, assignmentEvents);

            assertEquals(
                    1,
                    notificationsFor(fixture.firstAssigneeId(), fixture).getTotalElements()
            );
            assertEquals(
                    0,
                    notificationsFor(fixture.secondAssigneeId(), fixture).getTotalElements()
            );
        });
    }

    private Page<Notification> notificationsFor(UUID recipientId, Fixture fixture) {
        return notificationRepository
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        recipientId,
                        fixture.organizationId(),
                        PageRequest.of(0, 20)
                );
    }

    private Fixture createCommittedFixtures() {
        TransactionTemplate setup = new TransactionTemplate(transactionManager);
        return setup.execute(status -> {
            String unique = UUID.randomUUID().toString();
            User actor = createUser("task-race-actor-" + unique + "@example.com");
            User firstAssignee = createUser("task-race-first-" + unique + "@example.com");
            User secondAssignee = createUser("task-race-second-" + unique + "@example.com");
            Organization organization = Organization.createActive(
                    "Task assignment race test",
                    "task-assignment-race-" + unique
            );
            entityManager.persist(actor);
            entityManager.persist(firstAssignee);
            entityManager.persist(secondAssignee);
            entityManager.persist(organization);
            entityManager.flush();

            Membership actorMembership = Membership.createOwner(actor, organization);
            Membership firstMembership = Membership.createOwner(firstAssignee, organization);
            Membership secondMembership = Membership.createOwner(secondAssignee, organization);
            entityManager.persist(actorMembership);
            entityManager.persist(firstMembership);
            entityManager.persist(secondMembership);

            Workspace workspace = Workspace.create(organization, "Task race workspace");
            entityManager.persist(workspace);
            entityManager.flush();
            Project project = Project.create(workspace, "Task race project", null);
            entityManager.persist(project);
            entityManager.flush();
            Task task = Task.create(
                    project,
                    "Concurrent assignment task",
                    null,
                    TaskPriority.MEDIUM,
                    null,
                    0,
                    null
            );
            entityManager.persist(task);
            entityManager.flush();

            Fixture fixture = new Fixture(
                    actor.getId(),
                    actor.getEmail(),
                    firstAssignee.getId(),
                    secondAssignee.getId(),
                    organization.getId(),
                    actorMembership.getId(),
                    firstMembership.getId(),
                    secondMembership.getId(),
                    workspace.getId(),
                    project.getId(),
                    task.getId()
            );
            entityManager.clear();
            return fixture;
        });
    }

    private User createUser(String email) {
        return User.createForRegistration(email, "test-password-hash");
    }

    private void setAuthenticatedUser(Fixture fixture) {
        TeamOsPrincipal principal = new TeamOsPrincipal(
                fixture.actorId(),
                fixture.actorEmail(),
                null
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private void deleteFixtures(Fixture fixture) {
        TransactionTemplate cleanup = new TransactionTemplate(transactionManager);
        cleanup.executeWithoutResult(status -> {
            entityManager.clear();
            entityManager.createQuery(
                            "delete from Notification n where n.organization.id = :organizationId"
                    )
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery(
                            "delete from ActivityEvent e where e.organization.id = :organizationId"
                    )
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from Task t where t.id = :taskId")
                    .setParameter("taskId", fixture.taskId())
                    .executeUpdate();
            entityManager.createQuery("delete from Project p where p.id = :projectId")
                    .setParameter("projectId", fixture.projectId())
                    .executeUpdate();
            entityManager.createQuery("delete from Workspace w where w.id = :workspaceId")
                    .setParameter("workspaceId", fixture.workspaceId())
                    .executeUpdate();
            entityManager.createQuery("delete from Membership m where m.id in :membershipIds")
                    .setParameter("membershipIds", java.util.List.of(
                            fixture.actorMembershipId(),
                            fixture.firstMembershipId(),
                            fixture.secondMembershipId()
                    ))
                    .executeUpdate();
            entityManager.createQuery("delete from Organization o where o.id = :organizationId")
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from User u where u.id in :userIds")
                    .setParameter("userIds", java.util.List.of(
                            fixture.actorId(),
                            fixture.firstAssigneeId(),
                            fixture.secondAssigneeId()
                    ))
                    .executeUpdate();
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release task update");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while coordinating task updates", exception);
        }
    }

    private static boolean containsOptimisticLockFailure(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof OptimisticLockingFailureException
                    || current instanceof OptimisticLockException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record Fixture(
            UUID actorId,
            String actorEmail,
            UUID firstAssigneeId,
            UUID secondAssigneeId,
            UUID organizationId,
            UUID actorMembershipId,
            UUID firstMembershipId,
            UUID secondMembershipId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId
    ) {
    }
}
