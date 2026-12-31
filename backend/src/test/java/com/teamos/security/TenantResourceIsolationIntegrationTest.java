package com.teamos.security;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.project.entity.Project;
import com.teamos.project.service.ProjectService;
import com.teamos.project.service.ProjectUpdateCommand;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import com.teamos.task.service.TaskService;
import com.teamos.task.service.TaskUpdateCommand;
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.service.WorkspaceService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class TenantResourceIsolationIntegrationTest {

    private final EntityManager entityManager;
    private final WorkspaceService workspaceService;
    private final ProjectService projectService;
    private final TaskService taskService;

    @Autowired
    TenantResourceIsolationIntegrationTest(
            EntityManager entityManager,
            WorkspaceService workspaceService,
            ProjectService projectService,
            TaskService taskService
    ) {
        this.entityManager = entityManager;
        this.workspaceService = workspaceService;
        this.projectService = projectService;
        this.taskService = taskService;
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readQueriesReturnOnlyResourcesInTheAuthorizedOrganization() {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        authenticateAs(data.userId());

        assertEquals(1, workspaceService.findAllByOrganizationId(data.organizationId()).size());
        assertEquals(data.workspaceId(), workspaceService
                .findById(data.organizationId(), data.workspaceId())
                .getId());
        assertEquals(data.projectId(), projectService
                .findById(data.organizationId(), data.workspaceId(), data.projectId())
                .getId());
        assertEquals(1, projectService
                .findAllByWorkspaceId(data.organizationId(), data.workspaceId())
                .size());
        assertEquals(data.taskId(), taskService
                .findById(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId(),
                        data.taskId()
                )
                .getId());
        assertEquals(1, taskService
                .findAllByProjectId(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId()
                )
                .size());

        assertThrows(TenantResourceNotFoundException.class, () ->
                workspaceService.findById(data.organizationId(), data.otherWorkspaceId())
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                projectService.findById(
                        data.organizationId(),
                        data.otherWorkspaceId(),
                        data.otherProjectId()
                )
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                projectService.findById(
                        data.organizationId(),
                        data.workspaceId(),
                        data.otherProjectId()
                )
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                taskService.findById(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId(),
                        data.otherTaskId()
                )
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                taskService.findById(
                        data.organizationId(),
                        data.workspaceId(),
                        data.otherProjectId(),
                        data.otherTaskId()
                )
        );
        assertThrows(AccessDeniedException.class, () ->
                workspaceService.findById(data.otherOrganizationId(), data.otherWorkspaceId())
        );
    }

    @Test
    void writesCannotRenameOrUpdateResourcesOwnedByAnotherOrganization() {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        authenticateAs(data.userId());

        assertThrows(TenantResourceNotFoundException.class, () ->
                workspaceService.rename(
                        data.organizationId(),
                        data.otherWorkspaceId(),
                        "cross-tenant"
                )
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                projectService.updateDetails(
                        data.organizationId(),
                        data.workspaceId(),
                        data.otherProjectId(),
                        new ProjectUpdateCommand(true, "cross-tenant", false, null)
                )
        );
        assertThrows(TenantResourceNotFoundException.class, () ->
                taskService.update(
                        data.organizationId(),
                        data.workspaceId(),
                        data.otherProjectId(),
                        data.otherTaskId(),
                        taskUpdate("cross-tenant")
                )
        );

        entityManager.clear();
        assertEquals("Other workspace", entityManager.find(Workspace.class, data.otherWorkspaceId()).getName());
        assertEquals("Other project", entityManager.find(Project.class, data.otherProjectId()).getName());
        assertEquals("Other task", entityManager.find(Task.class, data.otherTaskId()).getTitle());
    }

    @Test
    void memberCannotRenameWorkspaceOrProjectButCanCollaborateOnTasks() {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        authenticateAs(data.userId());

        assertThrows(AccessDeniedException.class, () ->
                workspaceService.rename(data.organizationId(), data.workspaceId(), "forbidden")
        );
        assertThrows(AccessDeniedException.class, () ->
                projectService.updateDetails(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId(),
                        new ProjectUpdateCommand(true, "forbidden", false, null)
                )
        );

        Task updatedTask = taskService.update(
                data.organizationId(),
                data.workspaceId(),
                data.projectId(),
                data.taskId(),
                taskUpdate("Updated by member")
        );
        entityManager.flush();
        entityManager.refresh(updatedTask);

        assertEquals("Updated by member", updatedTask.getTitle());
        assertEquals(TaskStatus.IN_PROGRESS, updatedTask.getStatus());
        assertEquals(TaskPriority.HIGH, updatedTask.getPriority());
        assertEquals(5, updatedTask.getPosition());
    }

    @ParameterizedTest
    @EnumSource(value = MembershipRole.class, names = {"OWNER", "ADMIN"})
    void ownerAndAdminCanRenameResourcesInTheirOrganization(MembershipRole role) {
        TestData data = createTestData(
                role,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        authenticateAs(data.userId());

        Workspace workspace = workspaceService.rename(
                data.organizationId(),
                data.workspaceId(),
                "Renamed workspace"
        );
        Project project = projectService.updateDetails(
                data.organizationId(),
                data.workspaceId(),
                data.projectId(),
                new ProjectUpdateCommand(true, "Renamed project", false, null)
        );

        assertEquals("Renamed workspace", workspace.getName());
        assertEquals("Renamed project", project.getName());
    }

    @Test
    void suspendedMembershipCannotReadOrWriteResources() {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.SUSPENDED,
                OrganizationStatus.ACTIVE
        );
        authenticateAs(data.userId());

        assertThrows(AccessDeniedException.class, () ->
                workspaceService.findById(data.organizationId(), data.workspaceId())
        );
        assertThrows(AccessDeniedException.class, () ->
                taskService.update(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId(),
                        data.taskId(),
                        taskUpdate("should not update")
                )
        );
    }

    @Test
    void suspendedOrganizationCannotReadOrWriteResources() {
        assertOrganizationStatusDenied(OrganizationStatus.SUSPENDED);
    }

    @Test
    void archivedOrganizationCannotReadOrWriteResources() {
        assertOrganizationStatusDenied(OrganizationStatus.ARCHIVED);
    }

    private void assertOrganizationStatusDenied(OrganizationStatus status) {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                status
        );
        authenticateAs(data.userId());

        assertThrows(AccessDeniedException.class, () ->
                projectService.findById(
                        data.organizationId(),
                        data.workspaceId(),
                        data.projectId()
                )
        );
        assertThrows(AccessDeniedException.class, () ->
                workspaceService.rename(data.organizationId(), data.workspaceId(), "should not rename")
        );
    }

    private TestData createTestData(
            MembershipRole role,
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus
    ) {
        String suffix = UUID.randomUUID().toString();
        User user = createUser("tenant-" + suffix + "@example.com");
        Organization organization = createOrganization("primary-" + suffix, organizationStatus);
        Organization otherOrganization = createOrganization("other-" + suffix, OrganizationStatus.ACTIVE);

        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.persist(otherOrganization);
        entityManager.flush();

        Membership membership = createMembership(user, organization, role, membershipStatus);
        entityManager.persist(membership);

        Workspace workspace = createWorkspace(organization, "Workspace");
        Workspace otherWorkspace = createWorkspace(otherOrganization, "Other workspace");
        entityManager.persist(workspace);
        entityManager.persist(otherWorkspace);
        entityManager.flush();

        Project project = createProject(workspace, "Project");
        Project otherProject = createProject(otherWorkspace, "Other project");
        entityManager.persist(project);
        entityManager.persist(otherProject);
        entityManager.flush();

        Task task = createTask(project, "Task");
        Task otherTask = createTask(otherProject, "Other task");
        entityManager.persist(task);
        entityManager.persist(otherTask);
        entityManager.flush();

        return new TestData(
                user.getId(),
                organization.getId(),
                otherOrganization.getId(),
                workspace.getId(),
                project.getId(),
                task.getId(),
                otherWorkspace.getId(),
                otherProject.getId(),
                otherTask.getId()
        );
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private Organization createOrganization(String slug, OrganizationStatus status) {
        Organization organization = BeanUtils.instantiateClass(Organization.class);
        ReflectionTestUtils.setField(organization, "name", "Test Organization");
        ReflectionTestUtils.setField(organization, "slug", slug);
        ReflectionTestUtils.setField(organization, "status", status);
        return organization;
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

    private Workspace createWorkspace(Organization organization, String name) {
        Workspace workspace = BeanUtils.instantiateClass(Workspace.class);
        ReflectionTestUtils.setField(workspace, "organization", organization);
        ReflectionTestUtils.setField(workspace, "name", name);
        return workspace;
    }

    private Project createProject(Workspace workspace, String name) {
        Project project = BeanUtils.instantiateClass(Project.class);
        ReflectionTestUtils.setField(project, "workspace", workspace);
        ReflectionTestUtils.setField(project, "name", name);
        return project;
    }

    private Task createTask(Project project, String title) {
        Task task = BeanUtils.instantiateClass(Task.class);
        ReflectionTestUtils.setField(task, "project", project);
        ReflectionTestUtils.setField(task, "title", title);
        ReflectionTestUtils.setField(task, "description", "Test task");
        ReflectionTestUtils.setField(task, "status", TaskStatus.TODO);
        ReflectionTestUtils.setField(task, "priority", TaskPriority.MEDIUM);
        ReflectionTestUtils.setField(task, "dueDate", LocalDate.of(2026, 12, 31));
        ReflectionTestUtils.setField(task, "position", 0);
        return task;
    }

    private void authenticateAs(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private TaskUpdateCommand taskUpdate(String title) {
        return new TaskUpdateCommand(
                0L,
                true,
                title,
                true,
                "Updated description",
                true,
                TaskStatus.IN_PROGRESS,
                true,
                TaskPriority.HIGH,
                true,
                LocalDate.of(2027, 1, 15),
                true,
                5,
                false,
                null
        );
    }

    private record TestData(
            UUID userId,
            UUID organizationId,
            UUID otherOrganizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId,
            UUID otherWorkspaceId,
            UUID otherProjectId,
            UUID otherTaskId
    ) {
    }
}
