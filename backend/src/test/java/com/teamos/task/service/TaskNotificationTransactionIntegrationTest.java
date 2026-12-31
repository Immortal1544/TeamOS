package com.teamos.task.service;

import com.teamos.activity.entity.ActivityEvent;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.notification.dto.NotificationCreatedMessage;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.notification.repository.NotificationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.project.entity.Project;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.repository.TaskRepository;
import com.teamos.task.service.TaskUpdateCommand;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class TaskNotificationTransactionIntegrationTest {

    private final TaskService taskService;
    private final TaskRepository taskRepository;
    private final NotificationRepository notificationRepository;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @MockitoBean
    private SimpMessagingTemplate messagingTemplate;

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
    void sendsCommittedAssignmentToExactRecipientDestinationOnlyAfterCommit() {
        Fixture fixture = createCommittedFixtures();
        try {
            setAuthenticatedUser(fixture);
            TransactionTemplate commitTransaction = new TransactionTemplate(transactionManager);
            UUID taskId = commitTransaction.execute(status -> {
                Task task = taskService.create(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        "Committed notification verification task",
                        null,
                        TaskPriority.MEDIUM,
                        null,
                        0,
                        fixture.recipientId()
                );
                entityManager.flush();
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                verifyNoInteractions(messagingTemplate);
                assertEquals(1, notificationsFor(fixture).getTotalElements());
                return task.getId();
            });

            assertNotNull(taskId);
            Notification notification = notificationsFor(fixture).getContent().get(0);
            verify(messagingTemplate).convertAndSend(
                    eq(destination(fixture, fixture.recipientId())),
                    eq(new NotificationCreatedMessage(notification.getId()))
            );
            verifyNoMoreInteractions(messagingTemplate);
        } finally {
            SecurityContextHolder.clearContext();
            deleteFixtures(fixture);
        }
    }

    @Test
    void reassignmentNotifiesNewAssigneeAndNotPreviousAssignee() {
        Fixture fixture = createCommittedFixtures();
        try {
            setAuthenticatedUser(fixture);
            TransactionTemplate createTransaction = new TransactionTemplate(transactionManager);
            UUID taskId = createTransaction.execute(status -> {
                Task task = taskService.create(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        "Reassignment notification verification task",
                        null,
                        TaskPriority.MEDIUM,
                        null,
                        0,
                        fixture.recipientId()
                );
                entityManager.flush();
                verifyNoInteractions(messagingTemplate);
                return task.getId();
            });
            assertNotNull(taskId);
            verify(messagingTemplate).convertAndSend(
                    eq(destination(fixture, fixture.recipientId())),
                    org.mockito.ArgumentMatchers.any(NotificationCreatedMessage.class)
            );

            reset(messagingTemplate);
            setAuthenticatedUser(fixture.recipientId(), "recipient@example.com");
            TransactionTemplate reassignTransaction = new TransactionTemplate(transactionManager);
            reassignTransaction.executeWithoutResult(status -> {
                taskService.update(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        taskId,
                        assignmentUpdate(fixture.actorId())
                );
                entityManager.flush();
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                verifyNoInteractions(messagingTemplate);
            });

            Notification reassignment = notificationsForRecipient(
                    fixture,
                    fixture.actorId()
            ).getContent().get(0);
            assertEquals(NotificationType.TASK_REASSIGNED, reassignment.getNotificationType());
            verify(messagingTemplate).convertAndSend(
                    eq(destination(fixture, fixture.actorId())),
                    eq(new NotificationCreatedMessage(reassignment.getId()))
            );
            verifyNoMoreInteractions(messagingTemplate);
            assertEquals(1, notificationsFor(fixture).getTotalElements());
        } finally {
            SecurityContextHolder.clearContext();
            deleteFixtures(fixture);
        }
    }

    @Test
    void suppressesSelfNotificationsWithoutSending() {
        Fixture fixture = createCommittedFixtures();
        try {
            setAuthenticatedUser(fixture);
            TransactionTemplate commitTransaction = new TransactionTemplate(transactionManager);
            commitTransaction.executeWithoutResult(status -> {
                taskService.create(
                        fixture.organizationId(),
                        fixture.workspaceId(),
                        fixture.projectId(),
                        "Self assignment notification verification task",
                        null,
                        TaskPriority.MEDIUM,
                        null,
                        0,
                        fixture.actorId()
                );
                entityManager.flush();
                verifyNoInteractions(messagingTemplate);
            });

            verifyNoInteractions(messagingTemplate);
            assertEquals(0, notificationsForRecipient(fixture, fixture.actorId()).getTotalElements());
        } finally {
            SecurityContextHolder.clearContext();
            deleteFixtures(fixture);
        }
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
                verifyNoInteractions(messagingTemplate);

                status.setRollbackOnly();
                return createdTaskId;
            });

            assertNotNull(taskId);
            verifyNoInteractions(messagingTemplate);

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
        return notificationsForRecipient(fixture, fixture.recipientId());
    }

    private Page<Notification> notificationsForRecipient(Fixture fixture, UUID recipientId) {
        return notificationRepository
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        recipientId,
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
        setAuthenticatedUser(fixture.actorId(), fixture.actorEmail());
    }

    private void setAuthenticatedUser(UUID userId, String email) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, email, null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private static String destination(Fixture fixture, UUID recipientId) {
        return "/topic/organizations/" + fixture.organizationId()
                + "/users/" + recipientId + "/notifications";
    }

    private static TaskUpdateCommand assignmentUpdate(UUID assigneeId) {
        return new TaskUpdateCommand(
                0L,
                false, null,
                false, null,
                false, null,
                false, null,
                false, null,
                false, null,
                true, assigneeId
        );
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
