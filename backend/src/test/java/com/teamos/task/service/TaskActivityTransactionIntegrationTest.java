package com.teamos.task.service;

import com.teamos.activity.dto.ActivityResponse;
import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.repository.ActivityEventRepository;
import com.teamos.activity.service.ActivityService;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class TaskActivityTransactionIntegrationTest {

    private final TaskService taskService;
    private final ActivityService activityService;
    private final TaskRepository taskRepository;
    private final ActivityEventRepository activityEventRepository;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @Autowired
    TaskActivityTransactionIntegrationTest(
            TaskService taskService,
            ActivityService activityService,
            TaskRepository taskRepository,
            ActivityEventRepository activityEventRepository,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this.taskService = taskService;
        this.activityService = activityService;
        this.taskRepository = taskRepository;
        this.activityEventRepository = activityEventRepository;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
    }

    @Test
    void rollsBackTaskAndCreatedActivityEventTogether() {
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
                        "Atomicity verification task",
                        null,
                        TaskPriority.MEDIUM,
                        null,
                        0,
                        null
                );
                UUID createdTaskId = createdTask.getId();

                entityManager.flush();
                entityManager.clear();

                assertTrue(taskRepository.existsById(createdTaskId));
                List<ActivityResponse> taskEvents = activityService.findOrganizationActivity(
                                fixture.organizationId(),
                                0,
                                100
                        )
                        .items()
                        .stream()
                        .filter(event -> createdTaskId.equals(event.resourceId()))
                        .toList();
                assertEquals(1, taskEvents.size());
                ActivityResponse createdEvent = taskEvents.get(0);
                assertEquals(fixture.organizationId(), createdEvent.organizationId());
                assertEquals(createdTaskId, createdEvent.resourceId());
                assertEquals(ActivityEventType.TASK_CREATED, createdEvent.eventType());
                assertEquals(ActivityResourceType.TASK, createdEvent.resourceType());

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
                assertTrue(activityEventsFor(fixture.organizationId()).stream()
                        .noneMatch(event -> taskId.equals(event.getResourceId())));

                assertNotNull(entityManager.find(User.class, fixture.userId()));
                assertNotNull(entityManager.find(Organization.class, fixture.organizationId()));
                assertNotNull(entityManager.find(Membership.class, fixture.membershipId()));
                assertNotNull(entityManager.find(Workspace.class, fixture.workspaceId()));
                assertNotNull(entityManager.find(Project.class, fixture.projectId()));
            });
        } finally {
            SecurityContextHolder.clearContext();
            deleteFixtures(fixture);
        }
    }

    private Fixture createCommittedFixtures() {
        TransactionTemplate setupTransaction = new TransactionTemplate(transactionManager);
        return setupTransaction.execute(status -> {
            String unique = UUID.randomUUID().toString();
            String email = "activity-rollback-" + unique + "@example.com";
            User user = BeanUtils.instantiateClass(User.class);
            ReflectionTestUtils.setField(user, "email", email);
            ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");

            Organization organization = Organization.createActive(
                    "Activity rollback test",
                    "activity-rollback-" + unique
            );
            entityManager.persist(user);
            entityManager.persist(organization);

            Membership membership = Membership.createOwner(user, organization);
            entityManager.persist(membership);
            Workspace workspace = Workspace.create(organization, "Rollback test workspace");
            entityManager.persist(workspace);
            entityManager.flush();

            Project project = Project.create(workspace, "Rollback test project", null);
            entityManager.persist(project);
            entityManager.flush();

            Fixture fixture = new Fixture(
                    user.getId(),
                    email,
                    organization.getId(),
                    membership.getId(),
                    workspace.getId(),
                    project.getId()
            );
            entityManager.clear();
            return fixture;
        });
    }

    private void setAuthenticatedUser(Fixture fixture) {
        TeamOsPrincipal principal = new TeamOsPrincipal(fixture.userId(), fixture.email(), null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private List<ActivityEvent> activityEventsFor(UUID organizationId) {
        return activityEventRepository
                .findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
                        organizationId,
                        PageRequest.of(0, 100)
                )
                .getContent();
    }

    private void deleteFixtures(Fixture fixture) {
        TransactionTemplate cleanupTransaction = new TransactionTemplate(transactionManager);
        cleanupTransaction.executeWithoutResult(status -> {
            entityManager.clear();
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
            entityManager.createQuery(
                            "delete from Membership m where m.id = :membershipId"
                    )
                    .setParameter("membershipId", fixture.membershipId())
                    .executeUpdate();
            entityManager.createQuery(
                            "delete from Organization o where o.id = :organizationId"
                    )
                    .setParameter("organizationId", fixture.organizationId())
                    .executeUpdate();
            entityManager.createQuery("delete from User u where u.id = :userId")
                    .setParameter("userId", fixture.userId())
                    .executeUpdate();
        });
    }

    private record Fixture(
            UUID userId,
            String email,
            UUID organizationId,
            UUID membershipId,
            UUID workspaceId,
            UUID projectId
    ) {
    }
}
