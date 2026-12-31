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
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class TaskVersionConflictIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private MockMvc mockMvc;

    @Autowired
    TaskVersionConflictIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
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

    @Test
    void staleExpectedVersionReturns409Conflict() throws Exception {
        TestFixture fixture = createFixture();
        MockHttpSession session = authenticatedSession(fixture.userId());
        String taskPath = fixture.taskPath();

        // First update with correct version (0) succeeds
        mockMvc.perform(patch(taskPath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "title", "First update"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("First update"))
                .andExpect(jsonPath("$.version").value(1));

        // Second update with stale version (0) returns 409
        mockMvc.perform(patch(taskPath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "title", "Stale update"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value("Task version conflict: expected version 0 but current version is 1"));

        // Third update with correct version (1) succeeds
        mockMvc.perform(patch(taskPath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 1, "title", "Fresh update"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Fresh update"))
                .andExpect(jsonPath("$.version").value(2));
    }

    @Test
    void missingExpectedVersionReturns400BadRequest() throws Exception {
        TestFixture fixture = createFixture();
        MockHttpSession session = authenticatedSession(fixture.userId());

        mockMvc.perform(patch(fixture.taskPath())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("title", "Missing version"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void negativeExpectedVersionReturns400BadRequest() throws Exception {
        TestFixture fixture = createFixture();
        MockHttpSession session = authenticatedSession(fixture.userId());

        mockMvc.perform(patch(fixture.taskPath())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", -1, "title", "Negative version"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void successfulUpdateReturnsIncrementedVersion() throws Exception {
        TestFixture fixture = createFixture();
        MockHttpSession session = authenticatedSession(fixture.userId());

        MvcResult result = mockMvc.perform(patch(fixture.taskPath())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("expectedVersion", 0, "title", "Updated"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();
    }

    private TestFixture createFixture() {
        String suffix = UUID.randomUUID().toString();
        User user = createUser("version-conflict-" + suffix + "@example.com");
        Organization organization = createOrganization("version-conflict-" + suffix);
        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.persist(createMembership(user, organization));

        Workspace workspace = Workspace.create(organization, "Test workspace");
        entityManager.persist(workspace);
        entityManager.flush();

        Project project = Project.create(workspace, "Test project", null);
        entityManager.persist(project);
        entityManager.flush();

        Task task = Task.create(project, "Original task", null, TaskPriority.MEDIUM, null, 0, null);
        entityManager.persist(task);
        entityManager.flush();

        return new TestFixture(
                user.getId(),
                user.getEmail(),
                organization.getId(),
                workspace.getId(),
                project.getId(),
                task.getId()
        );
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private Organization createOrganization(String slug) {
        return Organization.createActive("Test Organization", slug);
    }

    private Membership createMembership(User user, Organization organization) {
        Membership membership = BeanUtils.instantiateClass(Membership.class);
        ReflectionTestUtils.setField(membership, "user", user);
        ReflectionTestUtils.setField(membership, "organization", organization);
        ReflectionTestUtils.setField(membership, "role", MembershipRole.OWNER);
        ReflectionTestUtils.setField(membership, "status", MembershipStatus.ACTIVE);
        return membership;
    }

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "test@example.com", null);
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

    private record TestFixture(
            UUID userId,
            String userEmail,
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId
    ) {
        String taskPath() {
            return "/api/v1/organizations/" + organizationId
                    + "/workspaces/" + workspaceId
                    + "/projects/" + projectId
                    + "/tasks/" + taskId;
        }
    }
}
