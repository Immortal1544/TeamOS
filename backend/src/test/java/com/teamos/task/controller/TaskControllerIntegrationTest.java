package com.teamos.task.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.project.entity.Project;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class TaskControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final TaskRepository taskRepository;
    private MockMvc mockMvc;

    @Autowired
    TaskControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            TaskRepository taskRepository
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.taskRepository = taskRepository;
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

    @ParameterizedTest
    @EnumSource(value = MembershipRole.class, names = {"OWNER", "ADMIN"})
    void ownerAndAdminCanCreateReadUpdateAssignAndUnassignTasks(MembershipRole role)
            throws Exception {
        TestData data = createTestData(role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        User assignee = createActiveMember(data.organization(), "assignee-" + UUID.randomUUID());
        User replacement = createActiveMember(data.organization(), "replacement-" + UUID.randomUUID());
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "title", "  Review release  ",
                                "description", "Release checklist",
                                "dueDate", "2027-04-05",
                                "position", 3,
                                "assigneeId", assignee.getId().toString()
                        ))))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.title").value("Review release"))
                .andExpect(jsonPath("$.status").value("TODO"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                .andExpect(jsonPath("$.dueDate").value("2027-04-05"))
                .andExpect(jsonPath("$.position").value(3))
                .andExpect(jsonPath("$.assigneeId").value(assignee.getId().toString()))
                .andExpect(jsonPath("$.organizationId").value(data.organizationId().toString()))
                .andExpect(jsonPath("$.workspaceId").value(data.workspaceId().toString()))
                .andExpect(jsonPath("$.projectId").value(data.projectId().toString()));

        mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(get(basePath + "/{taskId}", data.taskId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(data.taskId().toString()))
                .andExpect(jsonPath("$.version").value(0));

        String firstUpdate = mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.completedAt").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "expectedVersion", 1,
                                "title", "  Reassigned task  ",
                                "status", "DONE",
                                "assigneeId", replacement.getId().toString(),
                                "position", 5
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Reassigned task"))
                .andExpect(jsonPath("$.description").value("Task description"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                .andExpect(jsonPath("$.assigneeId").value(replacement.getId().toString()))
                .andExpect(jsonPath("$.position").value(5));

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":2,\"status\":\"IN_PROGRESS\",\"assigneeId\":null,"
                                + "\"description\":null,\"dueDate\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.completedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.assigneeId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.dueDate").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void memberCanCollaborateButCannotAssignEvenInMixedPatch() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        User target = createActiveMember(data.organization(), "member-target-" + UUID.randomUUID());
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "expectedVersion", 0,
                                "title", "Collaborative edit",
                                "description", "Updated",
                                "status", "DONE",
                                "priority", "URGENT",
                                "dueDate", "2026-11-25",
                                "position", 7
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Collaborative edit"))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.priority").value("URGENT"))
                .andExpect(jsonPath("$.completedAt").isNotEmpty());

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "expectedVersion", 1,
                                "title", "Must not partially apply",
                                "assigneeId", target.getId().toString()
                        ))))
                .andExpect(status().isForbidden());

        entityManager.flush();
        entityManager.clear();
        Task persisted = taskRepository.findById(data.taskId()).orElseThrow();
        assertEquals("Collaborative edit", persisted.getTitle());
        assertEquals(TaskStatus.DONE, persisted.getStatus());
        assertEquals(TaskPriority.URGENT, persisted.getPriority());
        assertEquals(7, persisted.getPosition());
        assertNull(persisted.getAssignee());
    }

    @Test
    void memberCannotCreateAssignOrReassignTasksThroughTheApi() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        User existingAssignee = createActiveMember(data.organization(), "existing-assignee-" + UUID.randomUUID());
        User replacementAssignee = createActiveMember(data.organization(), "replacement-assignee-" + UUID.randomUUID());
        Task existingTask = taskRepository.findById(data.taskId()).orElseThrow();
        existingTask.assignTo(existingAssignee);
        entityManager.flush();

        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "Member task", "position", 1))))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "assigneeId", replacementAssignee.getId().toString()))))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"assigneeId\":null}"))
                .andExpect(status().isForbidden());

        entityManager.flush();
        entityManager.clear();
        assertEquals(existingAssignee.getId(),
                taskRepository.findById(data.taskId()).orElseThrow().getAssignee().getId());
        assertEquals(1, taskRepository
                .findAllByProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationIdOrderByPositionAscIdAsc(
                        data.projectId(), data.workspaceId(), data.organizationId())
                .size());
    }

    @Test
    void assignmentRequiresAnActiveMembershipInTheSameOrganization() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        User suspendedMember = createMember(
                data.organization(),
                "suspended-member-" + UUID.randomUUID(),
                MembershipStatus.SUSPENDED
        );
        Organization foreignOrganization = createOrganization(
                "foreign-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(foreignOrganization);
        User foreignMember = createActiveMember(
                foreignOrganization,
                "foreign-member-" + UUID.randomUUID()
        );
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        for (String invalidAssigneeId : new String[] {
                UUID.randomUUID().toString(),
                suspendedMember.getId().toString(),
                foreignMember.getId().toString()
        }) {
            mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                            .session(session)
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("expectedVersion", 0, "assigneeId", invalidAssigneeId))))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Resource not found"));
        }

        entityManager.clear();
        Task persisted = taskRepository.findById(data.taskId()).orElseThrow();
        assertEquals("Existing task", persisted.getTitle());
        assertNull(persisted.getAssignee());
    }

    @Test
    void crossTenantAndMismatchedParentIdsCannotReadOrModifyTasks() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        Organization foreignOrganization = createOrganization(
                "foreign-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(foreignOrganization);
        Workspace foreignWorkspace = Workspace.create(foreignOrganization, "Foreign workspace");
        entityManager.persist(foreignWorkspace);
        entityManager.flush();
        Project foreignProject = Project.create(foreignWorkspace, "Foreign project", null);
        entityManager.persist(foreignProject);
        entityManager.flush();
        Task foreignTask = Task.create(
                foreignProject,
                "Foreign task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        entityManager.persist(foreignTask);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.userId());
        String validBase = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(get(basePath(data.organizationId(), foreignWorkspace.getId(), foreignProject.getId()))
                        .session(session))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(validBase + "/{taskId}", foreignTask.getId()).session(session))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch(validBase + "/{taskId}", foreignTask.getId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "title", "Cross-tenant edit"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(basePath(data.organizationId(), data.workspaceId(), foreignProject.getId()))
                        .session(session))
                .andExpect(status().isNotFound());

        entityManager.clear();
        assertEquals(
                "Foreign task",
                taskRepository.findById(foreignTask.getId()).orElseThrow().getTitle()
        );
        assertEquals(
                "Existing task",
                taskRepository.findById(data.taskId()).orElseThrow().getTitle()
        );
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"SUSPENDED"})
    void suspendedMembershipCannotReadOrWriteTasks(MembershipStatus status) throws Exception {
        assertInactiveAccessDenied(status, OrganizationStatus.ACTIVE);
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationStatus.class, names = {"SUSPENDED", "ARCHIVED"})
    void inactiveOrganizationCannotReadOrWriteTasks(OrganizationStatus status) throws Exception {
        assertInactiveAccessDenied(MembershipStatus.ACTIVE, status);
    }

    @Test
    void invalidTaskFieldsAndDatesDoNotPersistChanges() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", " ", "position", 0))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "x".repeat(201), "position", 0))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "Missing position"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "title", "Long description",
                                "description", "x".repeat(10_001),
                                "position", 0
                        ))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Bad date\",\"position\":0,\"dueDate\":\"2026-02-30\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "Negative position", "position", -1))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":null}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dueDate\":\"not-a-date\"}"))
                .andExpect(status().isBadRequest());

        entityManager.flush();
        entityManager.clear();
        assertEquals(1, taskRepository
                .findAllByProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationIdOrderByPositionAscIdAsc(
                        data.projectId(),
                        data.workspaceId(),
                        data.organizationId()
                )
                .size());
        assertEquals(
                "Existing task",
                taskRepository.findById(data.taskId()).orElseThrow().getTitle()
        );
    }

    @Test
    void taskEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get(basePath(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }

    private void assertInactiveAccessDenied(
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus
    ) throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                membershipStatus,
                organizationStatus
        );
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId(), data.projectId());

        mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "Denied", "position", 0))))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(basePath + "/{taskId}", data.taskId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "title", "Denied"))))
                .andExpect(status().isForbidden());

        entityManager.flush();
        entityManager.clear();
        assertEquals(
                "Existing task",
                taskRepository.findById(data.taskId()).orElseThrow().getTitle()
        );
        assertEquals(1, taskRepository
                .findAllByProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationIdOrderByPositionAscIdAsc(
                        data.projectId(),
                        data.workspaceId(),
                        data.organizationId()
                )
                .size());
    }

    private TestData createTestData(
            MembershipRole role,
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus
    ) {
        String suffix = UUID.randomUUID().toString();
        User user = createUser("task-" + suffix + "@example.com");
        Organization organization = createOrganization("task-" + suffix, organizationStatus);
        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.persist(createMembership(user, organization, role, membershipStatus));
        Workspace workspace = Workspace.create(organization, "Test workspace");
        entityManager.persist(workspace);
        entityManager.flush();
        Project project = Project.create(workspace, "Test project", null);
        entityManager.persist(project);
        entityManager.flush();
        Task task = Task.create(
                project,
                "Existing task",
                "Task description",
                TaskPriority.MEDIUM,
                LocalDate.of(2026, 12, 31),
                0,
                null
        );
        entityManager.persist(task);
        entityManager.flush();
        return new TestData(user.getId(), organization, workspace.getId(), project.getId(), task.getId());
    }

    private User createActiveMember(Organization organization, String emailPrefix) {
        return createMember(organization, emailPrefix, MembershipStatus.ACTIVE);
    }

    private User createMember(
            Organization organization,
            String emailPrefix,
            MembershipStatus status
    ) {
        User user = createUser(emailPrefix + "@example.com");
        entityManager.persist(user);
        entityManager.persist(createMembership(
                user,
                organization,
                MembershipRole.MEMBER,
                status
        ));
        entityManager.flush();
        return user;
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private Organization createOrganization(String slug, OrganizationStatus status) {
        Organization organization = Organization.createActive("Test Organization", slug);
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

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                context
        );
        return session;
    }

    private String json(Map<String, ?> value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private static String basePath(UUID organizationId, UUID workspaceId, UUID projectId) {
        return "/api/v1/organizations/" + organizationId
                + "/workspaces/" + workspaceId
                + "/projects/" + projectId
                + "/tasks";
    }

    private record TestData(
            UUID userId,
            Organization organization,
            UUID workspaceId,
            UUID projectId,
            UUID taskId
    ) {
        UUID organizationId() {
            return organization.getId();
        }
    }
}
