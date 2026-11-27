package com.teamos.task.service;

import com.teamos.activity.entity.ActivityEvent;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class TaskNotificationTransactionIntegrationTest {

    private final TaskService taskService;
    private final TaskRepository taskRepository;
    private final NotificationRepository notificationRepository;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @Autowired
    TaskNotificationTransactionIntegrationTest(
            TaskService taskService,
            TaskRepository taskRepository,
            NotificationRepository notificationRepository,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this.taskService = taskService;
        this.taskRepository = taskRepository;
        this.notificationRepository = notificationRepository;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
    }

    @Test
    void rollsBackTaskAndAssignmentNotificationTogether() {
        Fixture fixture = createCommittedFixtures();
        try {
            setAuthenticatedUser(fixture);

            TransactionTemplate rollbackTransaction = new TransactionTemplate(transactionManager);
            UUID taskId = rollbackTransaction.execute(status -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

                Task createdTask = taskService.create(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        "Notification atomicity verification task",
                        null,
                        TaskPriority.MEDIUM,
                        null,
                        0,
                        fixture.recipientId()
                );
                UUID createdTaskId = createdTask.getId();

                entityManager.flush();
                entityManager.clear();

                assertTrue(taskRepository.existsById(createdTaskId));
                Page<Notification> notifications = notificationsFor(fixture);
                assertEquals(1, notifications.getTotalElements());
                Notification notification = notifications.getContent().get(0);
                assertEquals(fixture.organizationId(), notification.getOrganizationId());
                assertEquals(fixture.recipientId(), notification.getRecipientId());
                assertEquals(createdTaskId, notification.getTaskId());
                assertEquals(NotificationType.TASK_ASSIGNED, notification.getNotificationType());

                status.setRollbackOnly();
                return createdTaskId;
            });

            assertNotNull(taskId);

            TransactionTemplate verificationTransaction = new TransactionTemplate(transactionManager);
            verificationTransaction.setPropagationBehavior(
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW
            );
            verificationTransaction.executeWithoutResult(status -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                entityManager.clear();

                assertFalse(taskRepository.existsById(taskId));
                assertEquals(0, notificationsFor(fixture).getTotalElements());
                assertEquals(
                        0,
                        notificationRepository.countByRecipient_IdAndOrganization_IdAndReadAtIsNull(
                                fixture.recipientId(),
                                fixture.organizationId()
                        )
                );

                assertNotNull(entityManager.find(User.class, fixture.actorId()));
                assertNotNull(entityManager.find(User.class, fixture.recipientId()));
                assertNotNull(entityManager.find(Organization.class, fixture.organizationId()));
                assertNotNull(entityManager.find(Membership.class, fixture.actorMembershipId()));
                assertNotNull(entityManager.find(Membership.class, fixture.recipientMembershipId()));
                assertNotNull(entityManager.find(Workspace.class, fixture.workspaceId()));
                assertNotNull(entityManager.find(Project.class, fixture.projectId()));
            });
        } finally {
            SecurityContextHolder.clearContext();
            deleteFixtures(fixture);
        }
    }

    private Page<Notification> notificationsFor(Fixture fixture) {
        return notificationRepository
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        fixture.recipientId(),
                        fixture.organizationId(),
                        PageRequest.of(0, 20)
                );
    }

    private Fixture createCommittedFixtures() {
        TransactionTemplate setupTransaction = new TransactionTemplate(transactionManager);
        return setupTransaction.execute(status -> {
            String unique = UUID.randomUUID().toString();
            String actorEmail = "notification-rollback-actor-" + unique + "@example.com";
            String recipientEmail = "notification-rollback-recipient-" + unique + "@example.com";
            User actor = createUser(actorEmail);
            User recipient = createUser(recipientEmail);
            Organization organization = Organization.createActive(
                    "Notification rollback test",
                    "notification-rollback-" + unique
            );
            entityManager.persist(actor);
            entityManager.persist(recipient);
            entityManager.persist(organization);
            entityManager.flush();

            Membership actorMembership = Membership.createOwner(actor, organization);
            Membership recipientMembership = Membership.createOwner(recipient, organization);
            entityManager.persist(actorMembership);
            entityManager.persist(recipientMembership);
            Workspace workspace = Workspace.create(organization, "Rollback test workspace");
            entityManager.persist(workspace);
            entityManager.flush();

            Project project = Project.create(workspace, "Rollback test project", null);
            entityManager.persist(project);
            entityManager.flush();

            Fixture fixture = new Fixture(
                    actor.getId(),
                    actorEmail,
                    recipient.getId(),
                    organization.getId(),
                    actorMembership.getId(),
                    recipientMembership.getId(),
                    workspace.getId(),
                    project.getId()
            );
            entityManager.clear();
            return fixture;
        });
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private void setAuthenticatedUser(Fixture fixture) {
        TeamOsPrincipal principal = new TeamOsPrincipal(fixture.actorId(), fixture.actorEmail(), null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private void deleteFixtures(Fixture fixture) {
        TransactionTemplate cleanupTransaction = new TransactionTemplate(transactionManager);
        cleanupTransaction.executeWithoutResult(status -> {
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
            entityManager.createQuery("delete from Task t where t.project.id = :projectId")
                    .setParameter("projectId", fixture.projectId())
                    .executeUpdate();
            entityManager.createQuery("delete from Project p where p.id = :projectId")
                    .setParameter("projectId", fixture.projectId())
                    .executeUpdate();
            entityManager.createQuery("delete from Workspace w where w.id = :workspaceId")
                    .setParameter("workspaceId", fixture.workspaceId())
                    .executeUpdate();
            entityManager.createQuery("delete from Membership m where m.id = :membershipId")
                    .setParameter("membershipId", fixture.actorMembershipId())
                    .executeUpdate();
            entityManager.createQuery("delete from Membership m where m.id = :membershipId")
                    .setParameter("membershipId", fixture.recipientMembershipId())
                    .executeUpdate();
            entityManager.createQuery("delete from Organization o where o.id = :organizationId")
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from User u where u.id = :userId")
                    .setParameter("userId", fixture.actorId())
                    .executeUpdate();
            entityManager.createQuery("delete from User u where u.id = :userId")
                    .setParameter("userId", fixture.recipientId())
                    .executeUpdate();
        });
    }

    private record Fixture(
            UUID actorId,
            String actorEmail,
            UUID recipientId,
            UUID organizationId,
            UUID actorMembershipId,
            UUID recipientMembershipId,
            UUID workspaceId,
            UUID projectId
    ) {
    }
}
