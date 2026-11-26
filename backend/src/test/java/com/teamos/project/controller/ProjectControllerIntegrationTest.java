package com.teamos.project.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.security.TeamOsPrincipal;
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

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
class ProjectControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final ProjectRepository projectRepository;
    private MockMvc mockMvc;

    @Autowired
    ProjectControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            ProjectRepository projectRepository
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.projectRepository = projectRepository;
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
    void ownerAndAdminCanCreateReadAndPatchProjects(MembershipRole role) throws Exception {
        TestData data = createTestData(role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "name", "  Roadmap  ",
                                "description", "Initial plan"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.name").value("Roadmap"))
                .andExpect(jsonPath("$.description").value("Initial plan"))
                .andExpect(jsonPath("$.organizationId").value(data.organizationId().toString()))
                .andExpect(jsonPath("$.workspaceId").value(data.workspaceId().toString()));

        mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get(basePath + "/{projectId}", data.projectId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(data.projectId().toString()));

        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "  Revised  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Revised"))
                .andExpect(jsonPath("$.description").value("Existing description"));

        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Revised"))
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void memberCanReadButCannotCreateOrUpdateProjects() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId());

        mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get(basePath + "/{projectId}", data.projectId()).session(session))
                .andExpect(status().isOk());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Forbidden"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Forbidden"))))
                .andExpect(status().isForbidden());

        entityManager.flush();
        entityManager.clear();
        assertEquals(
                "Existing project",
                projectRepository.findById(data.projectId()).orElseThrow().getName()
        );
        assertEquals(1, projectRepository
                .findAllByWorkspaceIdAndWorkspaceOrganizationId(
                        data.workspaceId(),
                        data.organizationId()
                )
                .size());
    }

    @Test
    void workspaceAndProjectIdsMustMatchTheNestedOrganizationHierarchy() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        Organization otherOrganization = createOrganization(
                "foreign-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        Workspace otherWorkspace = Workspace.create(otherOrganization, "Foreign workspace");
        entityManager.persist(otherWorkspace);
        entityManager.flush();
        Project otherProject = Project.create(otherWorkspace, "Foreign project", null);
        entityManager.persist(otherProject);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get(basePath(data.organizationId(), otherWorkspace.getId()))
                        .session(session))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(basePath(data.organizationId(), data.workspaceId())
                        + "/{projectId}", otherProject.getId())
                        .session(session))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch(basePath(data.organizationId(), data.workspaceId())
                        + "/{projectId}", otherProject.getId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Changed"))))
                .andExpect(status().isNotFound());

        entityManager.clear();
        assertEquals(
                "Foreign project",
                projectRepository.findById(otherProject.getId()).orElseThrow().getName()
        );
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"SUSPENDED"})
    void suspendedMembershipCannotReadOrChangeProjects(MembershipStatus membershipStatus)
            throws Exception {
        assertInactiveAccessDenied(membershipStatus, OrganizationStatus.ACTIVE);
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationStatus.class, names = {"SUSPENDED", "ARCHIVED"})
    void inactiveOrganizationCannotReadOrChangeProjects(OrganizationStatus organizationStatus)
            throws Exception {
        assertInactiveAccessDenied(MembershipStatus.ACTIVE, organizationStatus);
    }

    @Test
    void invalidRequestsDoNotCreateOrModifyProjects() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId(), data.workspaceId());

        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", " "))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "x".repeat(151)))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "name", "Valid",
                                "description", "x".repeat(10_001)
                        ))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", " "))))
                .andExpect(status().isBadRequest());

        entityManager.flush();
        entityManager.clear();
        assertEquals(
                "Existing project",
                projectRepository.findById(data.projectId()).orElseThrow().getName()
        );
        assertEquals(1, projectRepository
                .findAllByWorkspaceIdAndWorkspaceOrganizationId(
                        data.workspaceId(),
                        data.organizationId()
                )
                .size());
    }

    @Test
    void projectEndpointsRequireAuthentication() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        mockMvc.perform(get(basePath(organizationId, workspaceId)))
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
        String basePath = basePath(data.organizationId(), data.workspaceId());

        mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(basePath)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Denied"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(basePath + "/{projectId}", data.projectId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Denied"))))
                .andExpect(status().isForbidden());

        entityManager.flush();
        entityManager.clear();
        assertEquals(
                "Existing project",
                projectRepository.findById(data.projectId()).orElseThrow().getName()
        );
        assertEquals(1, projectRepository
                .findAllByWorkspaceIdAndWorkspaceOrganizationId(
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
        User user = createUser("project-" + suffix + "@example.com");
        Organization organization = createOrganization("project-" + suffix, organizationStatus);
        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.persist(createMembership(user, organization, role, membershipStatus));
        Workspace workspace = Workspace.create(organization, "Test workspace");
        entityManager.persist(workspace);
        entityManager.flush();
        Project project = Project.create(workspace, "Existing project", "Existing description");
        entityManager.persist(project);
        entityManager.flush();
        return new TestData(user.getId(), organization.getId(), workspace.getId(), project.getId());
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

    private static String basePath(UUID organizationId, UUID workspaceId) {
        return "/api/v1/organizations/" + organizationId + "/workspaces/" + workspaceId + "/projects";
    }

    private record TestData(UUID userId, UUID organizationId, UUID workspaceId, UUID projectId) {
    }
}
