package com.teamos.organization.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.repository.WorkspaceRepository;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class OrganizationWorkspaceControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final OrganizationRepository organizationRepository;
    private final WorkspaceRepository workspaceRepository;

    private MockMvc mockMvc;

    @Autowired
    OrganizationWorkspaceControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            OrganizationRepository organizationRepository,
            WorkspaceRepository workspaceRepository
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.organizationRepository = organizationRepository;
        this.workspaceRepository = workspaceRepository;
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
    void ownerAndAdminCanUpdateOrganizationAndManageWorkspaces(MembershipRole role)
            throws Exception {
        TestData data = createTestData(role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role.name()))
                .andExpect(jsonPath("$.slug").value(data.slug()));

        mockMvc.perform(patch("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "  Renamed Organization  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Organization"));

        MvcResult created = mockMvc.perform(post(
                                "/api/v1/organizations/{organizationId}/workspaces",
                                data.organizationId()
                        )
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "  New Workspace  ")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.organizationId").value(data.organizationId().toString()))
                .andExpect(jsonPath("$.name").value("New Workspace"))
                .andReturn();

        JsonNode response = objectMapper.readTree(created.getResponse().getContentAsString());
        UUID newWorkspaceId = UUID.fromString(response.get("id").asText());

        mockMvc.perform(patch(
                                "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                                data.organizationId(),
                                newWorkspaceId
                        )
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "Renamed Workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Workspace"));

        mockMvc.perform(get(
                        "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                        data.organizationId(),
                        newWorkspaceId
                ).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(newWorkspaceId.toString()));

        mockMvc.perform(get(
                        "/api/v1/organizations/{organizationId}/workspaces",
                        data.organizationId()
                ).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void memberCanReadButCannotUpdateOrganizationOrCreateOrRenameWorkspace() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get("/api/v1/organizations").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].role").value("MEMBER"));
        mockMvc.perform(get("/api/v1/organizations/{organizationId}/workspaces", data.organizationId())
                        .session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(patch("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "Forbidden Organization")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));

        mockMvc.perform(post("/api/v1/organizations/{organizationId}/workspaces", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "Forbidden Workspace")))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch(
                                "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                                data.organizationId(),
                                data.workspaceId()
                        )
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "Forbidden Rename")))
                .andExpect(status().isForbidden());

        entityManager.clear();
        assertEquals(
                "Test Organization",
                organizationRepository.findById(data.organizationId()).orElseThrow().getName()
        );
        assertEquals(
                "Test Workspace",
                workspaceRepository.findById(data.workspaceId()).orElseThrow().getName()
        );
        assertEquals(1, workspaceRepository.findAllByOrganizationId(data.organizationId()).size());
    }

    @Test
    void organizationListContainsOnlyCurrentUsersActiveMembershipsAndOrganizations()
            throws Exception {
        TestData active = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        Organization suspendedOrganization = createOrganization(
                "suspended-" + UUID.randomUUID(),
                OrganizationStatus.SUSPENDED
        );
        entityManager.persist(suspendedOrganization);
        entityManager.persist(createMembership(
                entityManager.find(com.teamos.user.entity.User.class, active.userId()),
                suspendedOrganization,
                MembershipRole.ADMIN,
                MembershipStatus.ACTIVE
        ));

        Organization otherUserOrganization = createOrganization(
                "other-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        com.teamos.user.entity.User otherUser = createUser(
                "other-" + UUID.randomUUID() + "@example.com"
        );
        entityManager.persist(otherUser);
        entityManager.persist(otherUserOrganization);
        entityManager.persist(createMembership(
                otherUser,
                otherUserOrganization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        ));
        entityManager.flush();

        mockMvc.perform(get("/api/v1/organizations").session(authenticatedSession(active.userId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(active.organizationId().toString()));
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"SUSPENDED"})
    void suspendedMembershipCannotReadOrMutateOrganizationOrWorkspace(MembershipStatus status)
            throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                status,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(
                                "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                                data.organizationId(),
                                data.workspaceId()
                        )
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "No change")))
                .andExpect(status().isForbidden());

        entityManager.clear();
        assertEquals(
                "Test Workspace",
                workspaceRepository.findById(data.workspaceId()).orElseThrow().getName()
        );
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationStatus.class, names = {"SUSPENDED", "ARCHIVED"})
    void inactiveOrganizationCannotBeAccessedOrChanged(OrganizationStatus status)
            throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                status
        );
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/organizations/{organizationId}/workspaces", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "No workspace")))
                .andExpect(status().isForbidden());

        entityManager.clear();
        assertEquals(
                1,
                workspaceRepository.findAllByOrganizationId(data.organizationId()).size()
        );
        assertEquals(
                "Test Workspace",
                workspaceRepository.findById(data.workspaceId()).orElseThrow().getName()
        );
    }

    @Test
    void crossTenantOrganizationAndWorkspaceIdsCannotReadOrWriteOtherTenantData()
            throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        Organization otherOrganization = createOrganization(
                "other-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        Workspace otherWorkspace = Workspace.create(otherOrganization, "Other Workspace");
        entityManager.persist(otherWorkspace);
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(get("/api/v1/organizations/{organizationId}", otherOrganization.getId())
                        .session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(
                        "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                        data.organizationId(),
                        otherWorkspace.getId()
                ).session(session))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));
        mockMvc.perform(patch(
                                "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}",
                                data.organizationId(),
                                otherWorkspace.getId()
                        )
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "Cross tenant")))
                .andExpect(status().isNotFound());

        entityManager.clear();
        assertEquals("Other Workspace", workspaceRepository
                .findById(otherWorkspace.getId())
                .orElseThrow()
                .getName());
    }

    @Test
    void invalidNamesReturnBadRequestWithoutChangingOrCreatingRecords() throws Exception {
        TestData data = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        MockHttpSession session = authenticatedSession(data.userId());

        mockMvc.perform(patch("/api/v1/organizations/{organizationId}", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "   ")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/organizations/{organizationId}/workspaces", data.organizationId())
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("name", "x".repeat(151))))
                .andExpect(status().isBadRequest());

        entityManager.clear();
        assertEquals(
                "Test Organization",
                organizationRepository.findById(data.organizationId()).orElseThrow().getName()
        );
        assertEquals(1, workspaceRepository.findAllByOrganizationId(data.organizationId()).size());
    }

    @Test
    void organizationEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/organizations"))
                .andExpect(status().isUnauthorized());
    }

    private TestData createTestData(
            MembershipRole role,
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus
    ) {
        String suffix = UUID.randomUUID().toString();
        com.teamos.user.entity.User user = createUser("management-" + suffix + "@example.com");
        Organization organization = createOrganization("organization-" + suffix, organizationStatus);
        entityManager.persist(user);
        entityManager.persist(organization);
        Membership membership = createMembership(user, organization, role, membershipStatus);
        entityManager.persist(membership);
        Workspace workspace = Workspace.create(organization, "Test Workspace");
        entityManager.persist(workspace);
        entityManager.flush();
        return new TestData(user.getId(), organization.getId(), organization.getSlug(), workspace.getId());
    }

    private com.teamos.user.entity.User createUser(String email) {
        com.teamos.user.entity.User user = BeanUtils.instantiateClass(
                com.teamos.user.entity.User.class
        );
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
            com.teamos.user.entity.User user,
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

    private String json(String field, String value) throws Exception {
        return objectMapper.writeValueAsString(java.util.Map.of(field, value));
    }

    private record TestData(UUID userId, UUID organizationId, String slug, UUID workspaceId) {
    }
}
